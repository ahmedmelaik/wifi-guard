# Wifi Guard

An Android app that shows how many devices are connected to your Wi-Fi and lists them. English and Arabic, light and dark.

- **Count and list:** name, type and IP address of each device, found by scanning the network the phone is on.
- **Block:** cuts a device off with one tap, through your router's own block list. You sign in to the router once.
- **Tools:** data by app, signal strength, speed test, security check, channels, network details (provider, external IP, ping, interface), and the phone's battery and memory.

Android 8.0 or later. No account and no ads. Made by [MKTaps](https://mktaps.com).

## Blocking

Only the router can cut a device off, so the app signs in to it with your router password and edits its block list. The password is kept encrypted on the phone and is sent only to your router. After each change the app reads the list back to confirm it.

The saved sign-in is tied to the network's name when the location permission is on. Without it, the app can only tell routers apart by address and make.

| Router | How |
| --- | --- |
| ZTE 5G routers and hotspots (MU5120, MU5250, G5) | `/ubus/` |
| Older ZTE hotspots | `goform` |
| Huawei 4G and 5G routers | `/api/` |
| Xiaomi and Redmi | `/cgi-bin/luci/` |
| ASUS | `appGet.cgi` |
| Netgear | SOAP |
| OpenWrt | `/ubus` |

These were written from public documentation and tested against stand-in routers, not against every real model. For any other router the app opens its settings page and lists the steps.

## Permissions and data

- **Location (optional):** Android needs it to show the Wi-Fi name and nearby networks. The app does not read or send your position.
- **Usage access (optional):** for data by app. The numbers stay on the phone.
- **Speed test:** runs only when you start it, against `speed.cloudflare.com`, and uses up to about 85 MB.
- **Network details:** opening this page asks `ipwho.is` for the internet provider and pings `8.8.8.8`. Both see your internet address.

Nothing else leaves your network. The full privacy policy is in the app, at the bottom of Home.

## How devices are found

Android does not let apps read the list of MAC addresses on the network, so the app tries to connect to every address. A device answers, refuses, or stays silent; an empty address fails with "no route to host". Names come from mDNS, UPnP, NetBIOS and the router's DNS.

A stray reply is not enough: a device has to announce itself, run a service, or answer twice in one scan. When you are signed in to the router, its own list of connected devices decides. OpenWrt is the exception, because it only gives a list of address leases. The list is used only when this phone is in it.

Whatever is not certain is listed apart and not counted: silent addresses, devices that stopped answering (they leave after two scans), and devices the router does not list.

Limits: a sleeping phone can be missed, guest networks hide devices from each other, and some devices do not share a name. MAC addresses are only known for devices that report them, mostly Windows PCs.

## Build

Open the folder in Android Studio, or run `./gradlew assembleDebug`. Every push builds an unsigned release APK and takes pictures of the screens on an emulator, under the Actions tab.
