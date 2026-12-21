#!/usr/bin/env python3
"""Reject malformed, simulator, or non-Swipe packages. This is not a signature or iPhone test."""
import hashlib
import plistlib
import stat
import struct
import sys
import zipfile
from pathlib import PurePosixPath

ROOT = "Payload/Swipe.app/"
FONT = "Montserrat-ExtraBold.ttf"
FONT_SHA256 = "71ae96f35f663a250ab9e2bc88a24cbdd6699e4bcac2b4e7892b571a253f3a3a"
MINIMUM = "15.0"
MINIMUM_MACHO = (15 << 16)

def require(ok, message):
    if not ok:
        raise ValueError(message)

def check(path):
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        require(len(names) == len(set(names)) and z.testzip() is None, "damaged file or repeated ZIP member")
        for name in names:
            parts = PurePosixPath(name).parts
            require(name in ("Payload/", ROOT) or name.startswith(ROOT), "unexpected IPA member")
            require(".." not in parts and "\\" not in name, "invalid ZIP member path")
            require(not stat.S_ISLNK(z.getinfo(name).external_attr >> 16), "unexpected symlink")
        info = plistlib.loads(z.read(ROOT + "Info.plist"))
        require(info.get("CFBundleExecutable") == "Swipe" and info.get("CFBundlePackageType") == "APPL",
                "not a Swipe application executable")
        require(info.get("CFBundleIdentifier") == "app.personal.swipe", "wrong bundle ID")
        require(info.get("CFBundleDisplayName") == "Swipe", "wrong display name")
        require(info.get("CFBundleShortVersionString") == "0.1.0" and info.get("CFBundleVersion") == "2",
                "wrong version")
        require(info.get("MinimumOSVersion") == MINIMUM, "wrong minimum iOS version")
        require(info.get("DTPlatformName") == "iphoneos" and info.get("CFBundleSupportedPlatforms") == ["iPhoneOS"],
                "not built for physically installable iPhoneOS")
        require(info.get("UIDeviceFamily") == [1], "expected iPhone-only native layout family")
        require(isinstance(info.get("NSPhotoLibraryUsageDescription"), str)
                and len(info["NSPhotoLibraryUsageDescription"]) >= 40, "missing photo-library permission explanation")
        require("NSPhotoLibraryAddUsageDescription" not in info, "unexpected separate add-only purpose")
        require(info.get("PHPhotoLibraryPreventAutomaticLimitedAccessAlert") is True, "limited-library policy missing")
        require(info.get("UIAppFonts") == [FONT], "shipped TTF not registered")
        require(hashlib.sha256(z.read(ROOT + FONT)).hexdigest() == FONT_SHA256, "unexpected bundled TTF")
        require(ROOT + "Montserrat-OFL.txt" in names, "missing SIL OFL")
        require("CFBundleIcons" in info and ROOT + "Assets.car" in names, "app icon or assets missing")
        privacy = plistlib.loads(z.read(ROOT + "PrivacyInfo.xcprivacy"))
        require(privacy.get("NSPrivacyTracking") is False and privacy.get("NSPrivacyCollectedDataTypes") == []
                and privacy.get("NSPrivacyTrackingDomains") == [], "unexpected tracking or data collection")
        require(ROOT + "embedded.mobileprovision" not in names, "unexpected embedded profile")
        require(not any(n.startswith(ROOT + "_CodeSignature/") for n in names), "expected unsigned build")
        member = z.getinfo(ROOT + "Swipe")
        require(bool(member.external_attr >> 16 & stat.S_IXUSR), "executable bit missing")
        binary = z.read(member)
        require(len(binary) >= 32 and binary[:4] == b"\xcf\xfa\xed\xfe", "expected thin 64-bit little-endian Mach-O")
        _, cpu, subtype, filetype, ncmds, cmdsize, _, _ = struct.unpack_from("<8I", binary)
        require(cpu == 0x0100000C and (subtype & 0xFFFFFF) in (0, 1) and filetype == 2,
                "expected baseline arm64 (not arm64e) executable")
        require(0 < ncmds <= 2048 and 32 + cmdsize <= len(binary), "invalid or truncated load commands")
        offset = 32
        versions = []
        for _ in range(ncmds):
            require(offset + 8 <= 32 + cmdsize, "truncated load command")
            command, size = struct.unpack_from("<II", binary, offset)
            require(size >= 8 and size % 8 == 0 and offset + size <= 32 + cmdsize, "invalid load command length")
            if command == 0x32:  # LC_BUILD_VERSION
                require(size >= 24, "truncated build version")
                platform, minimum, _, tool_count = struct.unpack_from("<IIII", binary, offset + 8)
                require(size == 24 + 8 * tool_count, "truncated tool metadata")
                versions.append((platform, minimum))
            offset += size
        require(offset == 32 + cmdsize and versions == [(2, MINIMUM_MACHO)],
                "requires a single baseline iOS 15 device load command, not simulator")
    return "IPA structure verified: Swipe, arm64 iPhoneOS, iOS 15+, purpose string, font and icon; not yet signed."

if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Use: python3 scripts/check-ipa.py path/to/Swipe.ipa")
    print(check(sys.argv[1]))
