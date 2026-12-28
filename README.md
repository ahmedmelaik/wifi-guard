# Wifi Guard

An Android app that shows how many devices are connected to your Wi-Fi and lists them. English and Arabic, light and dark.

- **Count and list:** name, type and IP address of each device, found by scanning the network the phone is on.
- **Block:** opens your router's settings page with steps for blocking a device. Only the router can cut a device off.

Android 8.0 or later. No location permission and no account; nothing leaves your network.

## How devices are found

Android does not let apps read the list of MAC addresses on the network, so the app tries to connect to every address. A device answers, refuses, or stays silent; an empty address fails with "no route to host". Names come from mDNS, UPnP, NetBIOS and the router's DNS.

Limits: a sleeping phone can be missed, guest networks hide devices from each other, and some devices do not share a name. MAC addresses are only known for devices that report them, mostly Windows PCs.

## Build

Open the folder in Android Studio, or run `./gradlew assembleDebug`. Every push builds an unsigned release APK and takes pictures of the screens on an emulator, under the Actions tab.
