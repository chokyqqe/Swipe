#!/usr/bin/env python3
"""Cross-platform source integrity checks; not a substitute for xcodebuild."""
import hashlib
import json
import plistlib
import re
import struct
import xml.etree.ElementTree as xml
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
project = (ROOT / "Swipe.xcodeproj/project.pbxproj").read_text()
workflow = ROOT / ".github/workflows/build-ios.yml"
if not workflow.is_file():
    workflow = ROOT.parent / ".github/workflows/build-ios.yml"
contents = workflow.read_text()
assert "working-directory: ios" in contents and "path: ios/build/package/Swipe.ipa" in contents
assert contents.count("workflow_dispatch:") == 1 and "  push:" not in contents
assert "  pull_request:" not in contents and "macos-26" in contents
assert "/Applications/Xcode_26.6.app" in contents
assert "persist-credentials: false" in contents
assert len(re.findall(r"uses: actions/[^@\s]+@[a-f0-9]{40}", contents)) == 2
assert "bash scripts/test-domain.sh" in contents and "bash scripts/build-ios.sh" in contents
assert "if-no-files-found: error" in contents
blocks = dict(re.findall(r"^    ([A-F0-9]{24}) = \{\n(.*?)^    \};", project, re.M | re.S))
assert len(blocks) == len(re.findall(r"^    [A-F0-9]{24} = \{", project, re.M))
def object_of(isa):
    found = [s for s in blocks.values() if f"isa = {isa};" in s]
    assert len(found) == 1
    return found[0]
def files_for(isa):
    refs = re.search(r"files = \(([^)]*)\);", object_of(isa))[1].split(",")
    return [re.search(r"path = \"?([^\";]+)", blocks[re.search(r"fileRef = ([A-F0-9]{24});", blocks[ref.strip()])[1]])[1]
            for ref in refs if ref.strip()]
sources = set(files_for("PBXSourcesBuildPhase"))
assert sources == {str(s.relative_to(ROOT / "Swipe")) for s in (ROOT / "Swipe").rglob("*.swift")}
assert {"SwipeApp.swift","SwipeGalleryView.swift","SwipeMediaPreview.swift","SwipePanels.swift","SwipeLibraryModel.swift",
        "SwipePhotoService.swift","SwipeReviewState.swift"} <= sources
resources = set(files_for("PBXResourcesBuildPhase"))
expected = {"Assets.xcassets","Fonts/Montserrat-ExtraBold.ttf","Licenses/Montserrat-OFL.txt",
            "Licenses/Montserrat-source.txt","PrivacyInfo.xcprivacy"}
assert resources == expected and all((ROOT / "Swipe" / p).exists() for p in resources)
native = xml.parse(ROOT / "Swipe.xcodeproj/xcshareddata/xcschemes/Swipe.xcscheme").getroot()
assert "Swipe.app" in {r.get("BuildableName") for r in native.iter("BuildableReference")}
assert re.findall(r"IPHONEOS_DEPLOYMENT_TARGET = ([^;]+);", project) == ["15.0","15.0"]
assert re.findall(r"TARGETED_DEVICE_FAMILY = ([^;]+);", project) == ["1","1"]
assert re.findall(r"PRODUCT_BUNDLE_IDENTIFIER = ([^;]+);", project) == ["app.personal.swipe","app.personal.swipe"]
assert "INFOPLIST_FILE = Swipe/Info.plist;" in project
assert "SystemCapabilities" not in project and "CODE_SIGN_ENTITLEMENTS" not in project
info = plistlib.loads((ROOT / "Swipe/Info.plist").read_bytes())
assert info["UIAppFonts"] == ["Montserrat-ExtraBold.ttf"]
assert info["NSPhotoLibraryUsageDescription"] and not info.get("NSPhotoLibraryAddUsageDescription")
assert info["PHPhotoLibraryPreventAutomaticLimitedAccessAlert"] is True
manifest = plistlib.loads((ROOT / "Swipe/PrivacyInfo.xcprivacy").read_bytes())
assert manifest["NSPrivacyTracking"] is False and not manifest["NSPrivacyCollectedDataTypes"]
sha = hashlib.sha256((ROOT / "Swipe/Fonts/Montserrat-ExtraBold.ttf").read_bytes()).hexdigest()
assert sha == "71ae96f35f663a250ab9e2bc88a24cbdd6699e4bcac2b4e7892b571a253f3a3a"
icon = ROOT / "Swipe/Assets.xcassets/AppIcon.appiconset"
for image in json.loads((icon / "Contents.json").read_text())["images"]:
    data = (icon / image["filename"]).read_bytes()
    size = int(image["size"].split("x")[0]) * int(image["scale"][0])
    assert struct.unpack(">II", data[16:24]) == (size,size) and data[25] == 2  # RGB PNG, no alpha
print(f"Source structure: {len(sources)} Swift app files, font digest, icon sizes, privacy, shared scheme and manual CI verified.")
