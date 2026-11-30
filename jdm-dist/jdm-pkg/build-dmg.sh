#!/bin/bash

chmod +x JDiskMark.app/Contents/MacOS/run

#getting VERSION variable
source ./version-utils.sh

#update Info.plist
bash update-info-version.sh

echo "Starting JDiskMark macOS DMG build..."

echo "Building DMG for version: $VERSION"

jpackage --input JDiskMark.app/Contents/MacOS \
         --name JDiskMark \
         --main-jar jdiskmark.jar \
         --main-class org.metricus.jdm.App \
         --type dmg \
         --app-version "$VERSION" \
         --icon JDiskMark.app/Contents/Resources/JDiskMark-beta.icns

if [ $? -eq 0 ]; then
  echo "DMG build completed successfully."
else
  echo "DMG build failed."
fi
