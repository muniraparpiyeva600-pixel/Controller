# LAN Remote

Android-to-Android remote screen/control prototype for devices owned or explicitly authorized by the user.

## Features
- Same-Wi-Fi LAN discovery
- IP-based device list
- Screen sharing with Android MediaProjection
- Touch and Back/Home control through Android Accessibility Service
- Persistent allow-list for controller IPs
- GitHub Actions debug APK build

## Important Android permissions
The target phone must explicitly approve screen capture through Android's MediaProjection dialog and enable the LAN Remote Accessibility Service before remote control can work.

## Build
GitHub Actions -> Build LAN Remote APK -> Artifacts -> LAN-Remote-debug.

This project is intentionally LAN-only and does not provide hidden or silent monitoring.
