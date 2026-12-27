"""Locate the SDK packages installed by CI."""

import re
from pathlib import Path

# Standalone D8 in Build Tools 37.0.0 cannot read the app's JVM 27 classes.
FIXTURE_JAVA_RELEASE = "17"


def pinned_sdk_paths(sdk: Path) -> tuple[Path, Path]:
    """Return the pinned Build Tools directory and the platform's android.jar."""
    installer = Path(__file__).with_name("ci_install_android_sdk.sh").read_text(encoding="utf-8")
    platforms = re.findall(r'^PLATFORM_PACKAGE="platforms;(android-\d+\.\d+)"$', installer, re.M)
    build_tools = re.findall(r'^BUILD_TOOLS_PACKAGE="build-tools;(\d+\.\d+\.\d+)"$', installer, re.M)
    if len(platforms) != 1 or len(build_tools) != 1:
        raise ValueError("Expected one stable platform and Build Tools pin in ci_install_android_sdk.sh")
    return sdk / "build-tools" / build_tools[0], sdk / "platforms" / platforms[0] / "android.jar"
