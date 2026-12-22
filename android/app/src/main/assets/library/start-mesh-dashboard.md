---
title: Sharing traffic on a mesh or local Wi-Fi
summary: A read-only web page of what your radio hears, for phones and laptops nearby
section: Start here
order: 40
---
One HF station can keep a whole camp informed. Turn on the mesh dashboard and every phone, tablet or laptop on the same Wi-Fi network (a mesh node, a travel router, a hotspot someone else runs) can open a web page showing what your radio is receiving. They need no app and no internet.

## Turning it on

1. Connect this tablet to the network: the mesh node's Wi-Fi, for example.
2. Go to Settings → Mesh dashboard and turn on **Share received traffic on the local network**.
3. The **Address** line shows where to point a browser, such as `http://10.41.0.7:8380/`. Tap it to copy it.
4. On any other device on that network, open a browser and go to that address.

The page has three views, refreshed every 10 seconds:

- **Traffic**: messages heard (and your own sends), newest first and grouped by day, with a filter. Incomplete messages are marked with how many parts are missing. Heartbeats are hidden until you turn them on.
- **Digest**: the same 24-hour roll-up as the Digest screen: needs, bulletins, check-ins. Anything that needs attention comes first.
- **Map**: stations placed by the grid squares they sent, on coastlines, borders and state lines, with lines to the stations you worked. Drag to move and scroll or pinch to zoom. Tap a station, on the map or in the list, for its distance, bearing, signal and who it was working. A number in a dot means that many stations share the square. **1 h / 6 h / 24 h** show only stations heard that recently, **Contacts** adds the lines between other stations, and **Grid** adds grid squares. The map comes from the tablet, so it needs no internet.

The dashboard runs while the receiver is on. It shows only what was on the air. Nothing can be sent, queued or changed from the page, so a visitor can't make your radio transmit.

## A PIN, if you want one

By default anyone on the network can look. To limit that, turn on **Require a PIN** and set 4 to 12 digits. Browsers then ask for a name and password: type anything as the name and the PIN as the password. Five wrong PINs from one device lock it out for 5 minutes, and 20 wrong PINs from everyone together lock everyone out for 5 minutes.

> NOTE: The page is plain HTTP. On a mesh with encryption turned on, the radio link protects it; on an open network, anyone nearby could read the traffic and the PIN. The traffic itself went out unencrypted over the air anyway, so the PIN mainly keeps casual visitors out.

## Where it listens

Only on the Wi-Fi (or Ethernet) network the tablet is connected to. Never on cellular data, a VPN, or the tablet's own hotspot. If the tablet moves to another network, the dashboard follows within about 15 seconds. If another app already uses the port, pick a different port in Settings (1024 to 65535).

## If the page won't open

- **Check the Address line first.** It says why the dashboard isn't running, if it isn't: the receiver is off, there's no Wi-Fi, the PIN isn't set, or the port is taken. Tapping it shows the same reason.
- **Open the address on this tablet.** If the page loads here but not on the other device, the dashboard is fine and the network is blocking the other device.
- **Turn off mobile data on the other device.** On a Wi-Fi network with no internet, a phone may send the request over cellular instead, and it never reaches the tablet.
- **Turn off client isolation on the access point.** Many access points have a setting (on OpenWrt and OpenMANET nodes: Network → Wireless → Edit → Advanced Settings → **Isolate Clients**) that lets each device reach the router but not other devices on the same Wi-Fi. The dashboard needs devices to reach each other. Turning it off lets any device on that Wi-Fi try to connect to the others, so do it only on a network you trust.

## What it shows about you

Your callsign, the grid square from Settings (the same one your heartbeats carry) and the band. To show less precision on the map, enter a 4-character grid in Settings.
