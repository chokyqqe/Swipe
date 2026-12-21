#!/usr/bin/env python3
"""Synthetic layouts only; does not create a functioning app or signed IPA."""
import importlib.util
import plistlib
import stat
import struct
import tempfile
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("check_ipa", root / "scripts/check-ipa.py")
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)
font = (root / "Swipe/Fonts/Montserrat-ExtraBold.ttf").read_bytes()
privacy = (root / "Swipe/PrivacyInfo.xcprivacy").read_bytes()

def fixture(path, platform=2, min_os=15, plist_min="15.0", permission=True, signature=False, invalid_path=False):
    payload = {
        "CFBundleExecutable": "Swipe", "CFBundlePackageType": "APPL",
        "CFBundleDisplayName": "Swipe", "CFBundleIdentifier": "app.personal.swipe",
        "CFBundleVersion": "2", "CFBundleShortVersionString": "0.1.0",
        "DTPlatformName": "iphoneos", "CFBundleSupportedPlatforms": ["iPhoneOS"], "UIDeviceFamily": [1],
        "MinimumOSVersion": plist_min, "CFBundleIcons": {}, "UIAppFonts": [checker.FONT],
        "PHPhotoLibraryPreventAutomaticLimitedAccessAlert": True,
    }
    if permission:
        payload["NSPhotoLibraryUsageDescription"] = "Показ фото и видео и подтверждённое удаление выбранных файлов."
    command = struct.pack("<6I", 0x32, 24, platform, min_os << 16, 26 << 16, 0)
    binary = struct.pack("<8I", 0xFEEDFACF, 0x0100000C, 0, 2, 1, len(command), 0, 0) + command
    member = zipfile.ZipInfo(checker.ROOT + "Swipe")
    member.external_attr = (stat.S_IFREG | 0o755) << 16
    with zipfile.ZipFile(path, "w") as z:
        z.writestr(member, binary)
        z.writestr(checker.ROOT + "Info.plist", plistlib.dumps(payload))
        z.writestr(checker.ROOT + checker.FONT, font)
        z.writestr(checker.ROOT + "Montserrat-OFL.txt", "synthetic license entry")
        z.writestr(checker.ROOT + "Assets.car", b"synthetic")
        z.writestr(checker.ROOT + "PrivacyInfo.xcprivacy", privacy)
        if signature:
            z.writestr(checker.ROOT + "_CodeSignature/CodeResources", b"synthetic")
        if invalid_path:
            z.writestr(checker.ROOT + "../../bad", b"synthetic")

with tempfile.TemporaryDirectory() as directory:
    p = Path(directory) / "non-installable-test-fixture.zip"
    fixture(p)
    assert "iOS 15+" in checker.check(p)
    for bad in ({"platform": 7}, {"min_os": 16}, {"plist_min": "17.0"}, {"permission": False},
                {"signature": True}, {"invalid_path": True}):
        fixture(p, **bad)
        try:
            checker.check(p)
        except ValueError:
            continue
        raise AssertionError(f"accepted invalid case: {bad}")
print("IPA inspection: one positive and six negative synthetic fixtures passed; no iPhone app produced.")
