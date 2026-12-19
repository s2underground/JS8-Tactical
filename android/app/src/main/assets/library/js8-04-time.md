---
title: 4. Time slots, frames and speeds
summary: Why the clock matters, how messages are cut into frames, and when to use Slow, Normal, Fast or Turbo
section: JS8 from zero
order: 40
---
# Everyone sends at the same moments
JS8 divides time into **slots**. In Normal speed a new slot starts every 15 seconds: at :00, :15, :30 and :45 of each minute. Every station that sends starts at the beginning of a slot and stops a little before the next one. The gap at the end gives everyone's software time to decode before the next slot.

Because the receiving software only looks for signals that start at slot boundaries, **your tablet's clock must be within about 2 seconds of the right time**, and within 1 second is better. A clock that's off sends at the wrong moment, and nobody decodes you; it also stops you decoding others.

[[diagram:timeslots|Stations start together at slot boundaries. A clock off by more than about 2 seconds isn't decoded.]]

# Keeping the clock right
- **With internet,** Android sets the clock itself. Check that "automatic date and time" is on in the tablet's settings.
- **With GPS but no internet,** don't count on Android: most tablets never set their clock from GPS, and nothing tells you whether yours did. Use **Sync clock from GPS** (Traffic's ⋮ menu, or Settings, Timing). It reads the time from a fresh GPS fix, shows how far off the tablet's clock is and how good the fix is, and sets the app's time correction when you tap Apply. No internet or cell service needed, and nothing is sent on the air.
- **Hearing stations,** turn on **Settings, Timing, Auto time sync**. The app then nudges its own clock to match the stations it decodes, once it hears three or more of them. On a quiet band, or as the first station on a net, sync from GPS first.
- **By hand:** Traffic's ⋮ menu → **Raw decodes, clock and audio details**, then its ⋮ menu: **Sync clock to next decode** and **Adjust time drift**.
- **With no GPS fix either** (indoors, or GPS jammed), use **Sync clock from WWV/CHU** (same menus). The time stations WWV and WWVH (USA, 2.5, 5, 10, 15 and 20 MHz) and CHU (Canada, 3.330, 7.850 and 14.670 MHz) send a tick every second and mark each minute. The app listens through the radio for 30 seconds to 2 minutes, works out how far off the tablet's clock is, and sets the correction when you tap Apply. With rig control it tunes the radio there and back by itself; without, you tune by hand. Nothing is sent while it listens, heartbeats and automatic replies included.

[[app:gps-time|Sync clock from GPS]]

[[app:wwv-time|Sync clock from WWV/CHU]]

[[app:settings|Settings: Timing]]

Good to know about GPS time:
- A GPS fix carries the time to well under a second, far closer than JS8 needs.
- Fake-location apps, and GPS jamming or spoofing, can give a wrong time. The app says so when a fix comes from a mock-location app, is weak, or would move the clock by more than 3 seconds, and leaves the decision to you.
- The correction is kept until you change it. If the tablet's own clock is set later (for example, internet comes back), sync again or reset the correction.
- Syncing from GPS was suggested by doodlecomms, whose GPS UTC Clock app (github.com/doodlecomms/gps_utc_clock) does it as a separate app.

Good to know about WWV and CHU time:
- The ticks give the time to a few milliseconds; the minute marker counts the whole seconds. If the clock looks more than 2 seconds out, the app keeps listening for WWV's time code to be sure of the minute (CHU's isn't read, so then it's your call).
- A grid square in Settings lets the app allow for the signal's travel time (a few to about 25 ms). It never leaves the tablet.
- Lower bands work best at night, higher ones by day. If nothing is heard, try another.
- The time decoding is adapted from doodlecomms' GPS UTC Clock + WWV Decoder (MIT licence).

# Frames
Each slot carries one **frame**: a small packet of about a dozen characters (it varies, because common words and callsigns are packed tightly). A longer message is cut into several frames sent in back-to-back slots. The first frame carries who it's from and who it's to; the last frame is marked so the receiver knows the message is complete (JS8Call shows this as **♢**).

[[diagram:frames|A message cut into frames. A missed frame leaves a gap; ♢ marks the end.]]

If one frame is lost to fading or interference, the rest still arrive. This app shows where the gap was ("missing frame") instead of quietly joining the text together, so you know to ask for a repeat.

# Speeds
JS8 has four speeds. Slower is more sensitive; faster gets messages through quicker when signals are strong.

- **Slow:** 30-second slots, 25 Hz wide, about 8 words per minute, decodes down to about −28 dB.
- **Normal:** 15-second slots, 50 Hz wide, about 16 words per minute, about −24 dB. **The default; use it to start every contact.**
- **Fast:** 10-second slots, 80 Hz wide, about 24 words per minute, about −20 dB.
- **Turbo:** 6-second slots, 160 Hz wide, about 40 words per minute, about −18 dB.

How to choose:
- Start in **Normal**.
- If the other station reports you well above the limit (say −10 or better), you can both move up to **Fast** or **Turbo** for long messages.
- If signals are near the limit, move to **Slow**.
- Both stations must use the same speed to hear each other. This app decodes all speeds at once, but sends in the one you pick.

# How long will it take?
Each frame takes a whole slot, so a message's time on air is **frames × slot length**. Type a message to see:

[[calc:airtime]]

> WARNING: JS8 keeps the transmitter on for most of every slot (about 84% of the time in Normal and Slow). Long messages heat the radio more than voice does. If you're not sure your radio can handle it, use no more than half its rated power.

[[guide:js8-05-reading|Next: reading a JS8 message]]
