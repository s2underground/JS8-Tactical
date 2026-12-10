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

- **Traffic**: messages heard (and your own sends), newest first, with a filter. Incomplete messages are marked with how many parts are missing.
- **Digest**: the same 24-hour roll-up as the Digest screen: needs, bulletins, check-ins.
- **Map**: stations placed by the grid squares they sent, lines to the stations you worked, and contacts between other stations. There are no map tiles, so it works with no internet. Distances and bearings are listed underneath.

The dashboard runs while the receiver is on. It shows only what was on the air. Nothing can be sent, queued or changed from the page, so a visitor can't make your radio transmit.

## A PIN, if you want one

By default anyone on the network can look. To limit that, turn on **Require a PIN** and set 4 to 12 digits. Browsers then ask for a name and password: type anything as the name and the PIN as the password. Five wrong PINs from one device lock it out for 5 minutes, and 20 wrong PINs from everyone together lock everyone out for 5 minutes.

> NOTE: The page is plain HTTP. On a mesh with encryption turned on, the radio link protects it; on an open network, anyone nearby could read the traffic and the PIN. The traffic itself went out unencrypted over the air anyway, so the PIN mainly keeps casual visitors out.

## Where it listens

Only on the Wi-Fi (or Ethernet) network the tablet is connected to. Never on cellular data, a VPN, or the tablet's own hotspot. If the tablet moves to another network, the dashboard follows within about 15 seconds. If another app already uses the port, pick a different port in Settings (1024 to 65535).

## What it shows about you

Your callsign, the grid square from Settings (the same one your heartbeats carry) and the band. To show less precision on the map, enter a 4-character grid in Settings.
