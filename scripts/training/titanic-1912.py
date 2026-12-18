#!/usr/bin/env python3
"""Builds the JS8-Training scenario "Titanic, 14-15 April 1912" (titanic-1912.json).

The wireless traffic of the night Titanic sank, from the inquiry records, replayed as JS8 traffic.
Edit the tables below and run this script; it writes
android/app/src/main/assets/training/titanic-1912.json. The script, not the JSON, is the source:
the "Message by message" section of the History screen is generated from the same table, so each
transmission and its original wording stay side by side.

Times: every transmission is written in New York time (75th meridian, UTC-5), the standard most of
the surviving wireless logs used. The scenario clock shows Titanic's own ship's time, taken as New
York time + 2 h 02 min (UTC-2:58). See the briefing's "Time" section for why, and how sure that is.

Callsigns: each ship keeps its 1912 call letters behind a "Q1" (Titanic's MGY is Q1MGY). JS8 and
the app only treat a token as a callsign if it has a digit, and the project uses Q-prefix calls
for anything made up; see docs/training-scenarios.md.

Run: python3 scripts/training/titanic-1912.py
"""
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "android/app/src/main/assets/training/titanic-1912.json"

SHIP_TIME = "-02:58"  # Titanic's apparent time that night, per Halpern's reconstruction

# ---------------------------------------------------------------------------------------------
# Sources, cited by key. Order is the order on the History screen.
# ---------------------------------------------------------------------------------------------
SOURCES = [
    ("mt", "US Senate inquiry: Mount Temple wireless log (procès-verbal)",
     "https://www.titanicinquiry.org/USInq/AmInq10PVMT01.php", "New York time"),
    ("olympic", "US Senate inquiry: Olympic wireless log (procès-verbal)",
     "https://www.titanicinquiry.org/USInq/AmInq18PVOlympic01.php", "New York time"),
    ("haddock1", "US Senate inquiry: Haddock and Moore on Olympic's messages, 15 April (part 1)",
     "https://www.titanicinquiry.org/USInq/AmInq18HadMoore01.php", None),
    ("haddock2", "US Senate inquiry: Haddock and Moore on Olympic's messages, 15 April (part 2)",
     "https://www.titanicinquiry.org/USInq/AmInq18HadMoore02.php", None),
    ("cottam_us", "US Senate inquiry: testimony of Harold Cottam, Carpathia's operator",
     "https://www.titanicinquiry.org/USInq/AmInq02Cottam02.php", None),
    ("cottam_bi", "British inquiry: testimony of Harold Cottam (day 15)",
     "https://www.titanicinquiry.org/BOTInq/BOTInq15Cottam02.php", None),
    ("evans_us", "US Senate inquiry: testimony of Cyril Evans, Californian's operator",
     "https://www.titanicinquiry.org/USInq2/AmInq08EvansCF01.php", None),
    ("evans_bi", "British inquiry: testimony of Cyril Evans (day 8)",
     "https://www.titanicinquiry.org/BOTInq/BOTInq08Evans01.php", None),
    ("bride_us", "US Senate inquiry: testimony of Harold Bride, Titanic's junior operator",
     "https://www.titanicinquiry.org/USInq/AmInq10Bride02.php", None),
    ("bi_ice", "British Wreck Commissioner's report: the ice messages received",
     "https://www.titanicinquiry.org/BOTInq/BOTReport/botRepMessages.php", None),
    ("caperace", "The Rooms (Newfoundland and Labrador): the Titanic disaster as experienced from Cape Race",
     "https://www.exhibits.therooms.ca/titanic/titanic_disaster_as_experienced_from_cape_race.pdf",
     "Cape Race log, Eastern (New York) time"),
    ("halpern", "Samuel Halpern: Titanic chronology, from the ships' wireless logs (2023)",
     "https://www.titanicology.com/Titanica/Chronology03-28-2023.pdf",
     "The time conversions used here: Titanic = New York + 2 h 02 min"),
    ("molony_time", "Senan Molony: The Titanic time enigma (Encyclopedia Titanica)",
     "https://encyclopedia-titanica.org/titanic-time-enigma.html",
     "Argues for New York + 1 h 33 min instead"),
    ("birma", "Senan Molony: Birma's wireless bears witness (Encyclopedia Titanica)",
     "https://encyclopedia-titanica.org/item/5395", "Birma's log entries"),
    ("calls", "Encyclopedia Titanica: Titanic's call letters MUC and MGY",
     "https://encyclopedia-titanica.org/titanics-call-letters-muc-mgy.html", None),
    ("natgeo", "National Geographic: why Titanic's first call for help wasn't an SOS",
     "https://www.nationalgeographic.com/history/article/why-titanic-first-call-help-not-sos-signal", None),
    ("radioact", "Radio Act of 1912, full text (earlyradiohistory.us)",
     "https://www.earlyradiohistory.us/1912act.htm", None),
    ("shipact", "Wireless Ship Act of 1910 and its 1912 amendment (Wikipedia)",
     "https://en.wikipedia.org/wiki/Wireless_Ship_Act_of_1910", None),
    ("radioact_wiki", "Radio Act of 1912 (Wikipedia)", "https://en.wikipedia.org/wiki/1912_Radio_Act", None),
    ("safety", "Changes in safety practices after the sinking of the Titanic (Wikipedia)",
     "https://en.wikipedia.org/wiki/Changes_in_safety_practices_after_the_sinking_of_the_Titanic", None),
    ("wreck", "Wreck of the Titanic (Wikipedia)", "https://en.wikipedia.org/wiki/Wreck_of_the_Titanic", None),
    ("upi", "UPI archive, 20 April 1912: Senate told Carpathia not source of fake Titanic report",
     "https://www.upi.com/Archives/1912/04/20/Senate-told-Carpathia-not-source-of-fake-Titanic-report/7174906138741/",
     None),
]
SRC = {key: i for i, (key, *_rest) in enumerate(SOURCES)}

# ---------------------------------------------------------------------------------------------
# Stations. grid: 4-character Maidenhead square of the position in the record, or None where the
# record gives none. Positions are from the sources named in each role.
# ---------------------------------------------------------------------------------------------
STATIONS = [
    # call, 1912 letters, grid, hz, snr, role
    ("Q1MGY", "MGY", "GN41", 1500, 6,
     "Titanic (MGY), White Star Line, westbound Southampton to New York on her maiden voyage. "
     "Operators Jack Phillips and Harold Bride. Shown at the position she sent in her distress calls, "
     "41°46'N 50°14'W (GN41); she actually sank about 13 nautical miles east-southeast of it (GN51)."),
    ("Q1MPA", "MPA", "GN51", 1180, -6,
     "Carpathia (MPA), Cunard, eastbound New York to the Mediterranean. One operator, Harold Cottam. "
     "About 58 miles south-east of the distress position, at about 41°10'N 49°12'W (Rostron's figure)."),
    ("Q1MLQ", "MLQ", "GN41", 1720, -4,
     "Mount Temple (MLQ), Canadian Pacific, westbound. Operator John Durrant. About 49 miles west of "
     "the distress position, at about 41°25'N 51°14'W. Her log is the fullest record of the night."),
    ("Q1MWL", "MWL", "GN42", 900, 2,
     "Californian (MWL), Leyland Line, westbound. One operator, Cyril Evans. Stopped for the night in "
     "field ice at about 42°05'N 50°07'W by her own reckoning, the nearest ship of all."),
    ("Q1MKC", "MKC", "FN90", 2050, -14,
     "Olympic (MKC), White Star Line, Titanic's sister, eastbound. About 500 miles west, at "
     "40°52'N 61°18'W when she gave her position. Captain Herbert Haddock."),
    ("Q1DFT", "DFT", "GM39", 1350, -8,
     "Frankfurt (DFT), North German Lloyd. About 150 miles south-west, at about 39°47'N 52°10'W "
     "(position from Halpern's chronology)."),
    ("Q1MBC", "MBC", "GN71", 2300, -16,
     "Baltic (MBC), White Star Line, eastbound for Liverpool; she turned back to help. Shown about 243 "
     "miles east of Titanic, the distance she gave; her exact position is not in the records used here."),
    ("Q1SBA", "SBA", "GN30", 1050, -10,
     "Birma (SBA), Russian American Line. Shown at the position she gave Titanic, 40°48'N 52°13'W; "
     "researchers dispute it, and her log's times do not fit the other logs."),
    ("Q1MGN", "MGN", "GN44", 1900, -12,
     "Virginian (MGN), Allan Line, eastbound from Halifax. About 170 miles north of the distress "
     "position, the distance she gave Cape Race; the square shown is derived from that."),
    ("Q1MCE", "MCE", "GN36", 650, -12,
     "Cape Race (MCE), the Marconi shore station in Newfoundland, about 400 nautical miles north-west. "
     "Operators Jack Goodwin, Walter Gray and Robert Hunston. It kept New York time."),
    ("Q1MRA", "MRA", None, 2500, -18,
     "Caronia (MRA), Cunard, eastbound. Sent the first ice warning of the day and later spread the "
     "distress call. Her position that night is not in the records used here."),
    ("Q1MMU", "MMU", None, 2650, -15,
     "Mesaba (MMU), Atlantic Transport Line, westbound through the ice field. Her position is not in "
     "the records used here."),
]

OPERATOR = ("Q0YOU", "GN36")


def nyt(day, clock):
    """A New York time on 14 or 15 April 1912 as an ISO time with its offset."""
    if clock.count(":") == 1:
        clock += ":00"
    return f"1912-04-{day:02d}T{clock}-05:00"


# ---------------------------------------------------------------------------------------------
# Transmissions: (id, day, NY time, from, to, text, extra, wording, sources)
#   to: a station, "@ALLCALL", or None for free text addressed in its body (ships with no call
#       letters in the records used here)
#   extra: dict of overrides (snr, lostFrames, relay)
#   wording: the record. A quoted phrase is the record's wording; text after "Gist:" is a close
#       paraphrase of the log entry; "Reconstructed:" means the log says only that it happened.
# ---------------------------------------------------------------------------------------------
TX = [
    # --- Sunday 14 April: the ice warnings -------------------------------------------------
    ("caronia", 14, "07:10", "Q1MRA", "Q1MGY",
     "CAPT TITANIC. WESTBOUND STEAMERS REPORT BERGS GROWLERS AND FIELD ICE IN 42N FROM 49W TO 51W 12 APRIL. COMPLIMENTS BARR",
     {}, "\"Westbound steamers report bergs, growlers and field ice in 42° N. from 49° to 51° W., 12th April.\" "
     "Received 9 a.m. Titanic time; Captain Smith acknowledged it.", ["bi_ice", "halpern"]),
    ("caronia-ack", 14, "08:26", "Q1MGY", "Q1MRA",
     "CAPT CARONIA. THANKS FOR MESSAGE AND INFORMATION. HAVE HAD VARIABLE WEATHER THROUGHOUT. SMITH",
     {}, "Gist: Smith thanks Caronia and reports variable weather.", ["halpern"]),
    ("noordam", 14, "09:45", "Q1MRA", "Q1MGY",
     "CAPT TITANIC FROM NOORDAM. MUCH ICE REPORTED IN 42 24N TO 42 45N AND 49 50W TO 50 20W. KROL",
     {"relay": True}, "Gist: Noordam's ice report, passed on by Caronia: ice at 42°24'-42°45'N, 49°50'-50°20'W. "
     "Signed Captain Krol.", ["halpern"]),
    ("noordam-ack", 14, "10:29", "Q1MGY", "Q1MRA",
     "PSE PASS TO NOORDAM. THANKS FOR ICE REPORT. SMITH",
     {}, "Gist: Smith acknowledges the Noordam warning through Caronia.", ["halpern"]),
    ("baltic", 14, "11:52", "Q1MBC", "Q1MGY",
     "CAPT SMITH TITANIC. MODERATE VARIABLE WINDS AND CLEAR FINE WEATHER SINCE LEAVING. GREEK STEAMER ATHENAI "
     "REPORTS PASSING ICEBERGS AND LARGE QUANTITIES OF FIELD ICE TODAY IN 41 51N 49 52W. GERMAN OIL TANKER "
     "DEUTSCHLAND NOT UNDER CONTROL 40 42N 55 11W. WISH YOU AND TITANIC ALL SUCCESS. COMMANDER",
     {}, "Quoted in the British report: Athenai \"reports passing icebergs and large quantities of field ice "
     "to-day in lat. 41° 51' N., long. 49° 52' W.\", plus the disabled tanker Deutschland at 40°42'N 55°11'W. "
     "Received 1:42 p.m. Titanic time.", ["bi_ice", "halpern"]),
    ("baltic-ack", 14, "12:55", "Q1MGY", "Q1MBC",
     "THANKS FOR YOUR MESSAGE AND GOOD WISHES. HAD FINE WEATHER SINCE LEAVING. SMITH",
     {}, "Gist: Smith thanks Baltic and reports fine weather.", ["halpern"]),
    ("carpathia-tr", 14, "17:10", "Q1MGY", "Q1MPA",
     "TR TITANIC WESTBOUND. 1 PASSENGER MSG FOR YOU",
     {}, "Reconstructed: the logs record a routine exchange of TRs (a ship's name, course and traffic) and "
     "one passenger message from Titanic, not their words.", ["halpern"]),
    ("californian-tr", 14, "17:20", "Q1MWL", "Q1MGY",
     "TR CALIFORNIAN WESTBOUND. NIL",
     {}, "Reconstructed: Titanic and Californian exchanged signals with no traffic (\"nil\").", ["halpern"]),
    ("antillian", 14, "17:35", "Q1MWL", None,
     "CAPT ANTILLIAN. 6.30 PM APPARENT SHIP TIME 42 3N 49 9W. THREE LARGE BERGS 5 MILES TO SOUTHWARD OF US. REGARDS LORD",
     {}, "\"Latitude 42 3 north, longitude 49 9 west. Three large bergs 5 miles to southward of us. Regards.\" "
     "Signed Lord; sent 5:35 p.m. New York time. Titanic's operators overheard it.", ["evans_us", "bi_ice"]),
    ("evans-offer", 14, "17:40", "Q1MWL", "Q1MGY",
     "HERE IS A MSG. AN ICE REPORT",
     {}, "Evans: \"Here is a message; an ice report.\" The time is approximate.", ["evans_us"]),
    ("evans-offer-reply", 14, "17:41", "Q1MGY", "Q1MWL",
     "ITS ALL RIGHT OM",
     {}, "Titanic: \"It's all right, old man.\"", ["evans_us"]),
    ("cr-1", 14, "19:25", "Q1MGY", "Q1MCE",
     "QRV. HAVE BATCH OF PASSENGER TELEGRAMS FOR NEW YORK",
     {}, "Reconstructed: Titanic came within range of Cape Race in the evening and worked it for hours with "
     "passenger telegrams. Their texts are not shown.", ["bi_ice", "evans_us"]),
    ("amerika", 14, "19:30", "Q1MGY", "Q1MCE",
     "HYDROGRAPHIC OFFICE WASHINGTON DC. AMERIKA PASSED TWO LARGE ICEBERGS IN 41 27N 50 8W ON 14 APRIL",
     {"relay": True}, "\"Amerika passed two large icebergs in 41° 27' N., 50° 8' W., on the 14th April.\" Received "
     "from Amerika about 1:45 p.m. Titanic time for relay; held until Titanic was in range of Cape Race. It "
     "never reached the bridge.", ["bi_ice", "halpern"]),
    ("cr-2", 14, "19:40", "Q1MCE", "Q1MGY",
     "RR. QRV FOR YOUR TELEGRAMS",
     {}, "Reconstructed: Cape Race's side of the evening's traffic.", ["halpern"]),
    ("mesaba", 14, "19:50", "Q1MMU", "Q1MGY",
     "TITANIC AND ALL EASTBOUND SHIPS. ICE REPORT IN 42N TO 41 25N 49W TO 50 30W. SAW MUCH HEAVY PACK ICE AND "
     "GREAT NUMBER LARGE ICEBERGS ALSO FIELD ICE. WEATHER GOOD CLEAR",
     {}, "\"Ice report in lat. 42° N. to 41° 25' N., long. 49° to long. 50° 30' W.\": heavy pack ice, a great "
     "number of large icebergs, field ice. Received 9:40 p.m. Titanic time. It never reached the Master or any "
     "officer.", ["bi_ice", "halpern"]),
    ("mesaba-ack", 14, "19:53", "Q1MGY", "Q1MMU",
     "RECEIVED THANKS",
     {}, "Reconstructed: the British report says Captain Smith never acknowledged it; Titanic's operator "
     "receipted it as traffic.", ["bi_ice"]),
    ("cr-3", 14, "20:15", "Q1MGY", "Q1MCE",
     "PASSENGER TELEGRAM FOR NEW YORK. TEXT NOT RECORDED",
     {}, "Reconstructed (placeholder for the passenger traffic).", ["halpern"]),
    ("cr-4", 14, "20:45", "Q1MGY", "Q1MCE",
     "PASSENGER TELEGRAM FOR NEW YORK. TEXT NOT RECORDED",
     {}, "Reconstructed (placeholder for the passenger traffic).", ["halpern"]),
    ("ice-stopped", 14, "21:05", "Q1MWL", "Q1MGY",
     "SAY OM WE ARE STOPPED AND SURROUNDED BY ICE",
     {"snr": 12}, "Senate: \"Say, old man, we are stopped and surrounded by ice.\" British inquiry: \"We are "
     "stopped and surrounded by ice.\" About 11 p.m. Californian time, 9:05 p.m. New York time. Californian was "
     "so close that her signal was very loud in Titanic's headphones.", ["evans_us", "evans_bi", "halpern"]),
    ("shut-up", 14, "21:06", "Q1MGY", "Q1MWL",
     "SHUT UP SHUT UP I AM BUSY. I AM WORKING CAPE RACE",
     {}, "Senate: \"Shut up, shut up, I am busy; I am working Cape Race.\" British inquiry: \"Keep out.\"",
     ["evans_us", "evans_bi"]),
    ("cr-5", 14, "21:15", "Q1MGY", "Q1MCE",
     "PASSENGER TELEGRAM FOR NEW YORK. TEXT NOT RECORDED",
     {}, "Reconstructed (placeholder). Evans still heard Titanic working Cape Race at 11:25 p.m. Californian "
     "time.", ["evans_us"]),
    ("cr-6", 14, "21:30", "Q1MGY", "Q1MCE",
     "PASSENGER TELEGRAM FOR NEW YORK. TEXT NOT RECORDED",
     {}, "Reconstructed (placeholder).", ["evans_us"]),

    # --- The distress traffic ----------------------------------------------------------------
    ("cqd-1", 14, "22:25", "Q1MGY", "@ALLCALL",
     "CQD CQD. REQUIRE ASSISTANCE. POSITION 41 44N 50 24W",
     {}, "Cape Race, 10:25 p.m.: CQD, position 41.44 N 50.24 W, \"about 380 miles SSE of Cape Race\". Mount "
     "Temple logged the same call at 10:25. The first position was soon corrected.", ["caperace", "mt", "halpern"]),
    ("mt-answer", 14, "22:26", "Q1MLQ", "Q1MGY",
     "ANSWERING YOUR CQD. GA",
     {}, "Gist: Mount Temple answered.", ["mt"]),
    ("mt-reply", 14, "22:27", "Q1MGY", "Q1MLQ",
     "CANNOT HEAR YOU. COME AT ONCE. HAVE STRUCK BERG",
     {}, "Gist: Titanic could not read Mount Temple, asked her to come at once: \"Have struck berg.\"", ["mt"]),
    ("cqd-2", 14, "22:33", "Q1MGY", "@ALLCALL",
     "CQD CQD. CORRECTED POSITION 41 46N 50 14W. HAVE STRUCK ICEBERG",
     {}, "Cape Race, 10:35 p.m.: corrected position 41.46N 50.14W, \"have struck iceberg\".", ["caperace", "halpern"]),
    ("cottam-1", 14, "22:35", "Q1MPA", "Q1MGY",
     "I SAY OM DO YOU KNOW THERE IS A BATCH OF MSGS COMING THROUGH FOR YOU FROM MCC CAPE COD",
     {}, "Gist: Cottam, about to go to bed, called Titanic to tell her Cape Cod (MCC) had messages for her. "
     "10:35 p.m. New York time \"exactly\", by a note he found later.", ["cottam_bi", "halpern"]),
    ("cottam-2", 14, "22:36:20", "Q1MGY", "Q1MPA",
     "COME AT ONCE. WE HAVE STRUCK A BERG. IT IS A CQD OM. POSITION 41 46N 50 14W",
     {}, "Cottam: \"Come at once. It is a C. Q. D., old man.\"", ["cottam_us", "halpern"]),
    ("cottam-3", 14, "22:38", "Q1MPA", "Q1MGY",
     "SHALL I TELL MY CAPTAIN? DO YOU REQUIRE ASSISTANCE?",
     {}, "Gist: Cottam asked whether to tell his captain.", ["halpern"]),
    ("cottam-4", 14, "22:39", "Q1MGY", "Q1MPA",
     "YES. COME QUICK",
     {}, "Gist: Titanic said yes, come quick.", ["halpern"]),
    ("dft-1", 14, "22:42", "Q1MGY", "Q1DFT",
     "POSITION 41 46N 50 14W. ARE YOU COMING TO OUR ASSISTANCE?",
     {}, "Mount Temple, 10:48 p.m.: Titanic gave Frankfurt her position and asked if she was coming.", ["mt", "halpern"]),
    ("caronia-relay", 14, "22:45", "Q1MRA", "@ALLCALL",
     "TITANIC SENDING CQD. STRUCK ICEBERG. POSITION 41 46N 50 14W",
     {}, "Cape Race, 10:45 p.m.: Caronia circulated the news \"to Baltic and all ships that can hear\".",
     ["caperace"]),
    ("dft-2", 14, "22:44", "Q1DFT", "Q1MGY",
     "WHAT IS THE MATTER WITH U?",
     {}, "Mount Temple's log: Frankfurt asked what was wrong.", ["mt"]),
    ("dft-3", 14, "22:46", "Q1MGY", "Q1DFT",
     "WE HAVE STRUCK ICEBERG AND SINKING. PLEASE TELL CAPTAIN TO COME",
     {}, "Logged by Mount Temple and Cape Race (\"Have struck iceberg and sinking\").", ["mt", "caperace", "halpern"]),
    ("carpathia-coming", 14, "22:47", "Q1MPA", "Q1MGY",
     "CAPT SAYS WE ARE COMING AT ONCE. DOUBLE WATCH IN ENGINE ROOM. MAKING 15 TO 16 KNOTS. GET YOUR BOATS READY",
     {}, "Gist of Captain Rostron's reply as Cottam described it: heading for her position, double watch in "
     "the engine room, 15 to 16 knots, get the boats ready.", ["cottam_us", "halpern"]),
    ("dft-4", 14, "22:48", "Q1DFT", "Q1MGY",
     "OK. WILL TELL THE BRIDGE RIGHT AWAY",
     {}, "Gist: Frankfurt would notify the bridge immediately.", ["mt"]),
    ("all-right", 14, "22:52", "Q1MGY", "Q1MPA",
     "ALL RIGHT",
     {}, "Halpern: Carpathia confirmed both positions; Titanic replied \"All right\".", ["halpern"]),
    ("olympic-calling", 14, "22:53", "Q1MPA", "Q1MGY",
     "OLYMPIC IS CALLING YOU",
     {}, "Gist: Cottam told Titanic that Olympic was calling her.", ["halpern"]),
    ("steam", 14, "22:54", "Q1MGY", "Q1MPA",
     "CANNOT READ HIM. TOO MUCH NOISE OF ESCAPING STEAM",
     {}, "Gist: Titanic could not read Olympic over the noise of steam blowing off.", ["halpern"]),
    ("sos-1", 14, "22:56", "Q1MGY", "@ALLCALL",
     "SOS SOS CQD CQD. SINKING. POSITION 41 46N 50 14W",
     {}, "Mount Temple, 10:55 p.m.: \"MGY sending S.O.S.\"", ["mt", "natgeo"]),
    ("call-olympic", 14, "22:58", "Q1MGY", "Q1MKC",
     "CQD. REQUIRE IMMEDIATE ASSISTANCE",
     {}, "Mount Temple, 10:57 p.m.: Titanic calling Olympic.", ["mt"]),
    ("olympic-answers", 14, "23:00", "Q1MKC", "Q1MGY",
     "ANSWERING YOUR CQD. GA",
     {}, "Olympic's log, 11 p.m.: distress signals heard, \"answered at once\".", ["olympic"]),
    ("call-virginian", 14, "23:01", "Q1MGY", "Q1MGN",
     "CQD CQD. REQUIRE ASSISTANCE",
     {}, "Mount Temple, 11:00 p.m.: Titanic calling Virginian, and CQD.", ["mt"]),
    ("olympic-posn", 14, "23:10", "Q1MGY", "Q1MKC",
     "POSITION 41 46N 50 14W. WE HAVE STRUCK AN ICEBERG",
     {}, "Olympic's log, 11:10 p.m.: \"41.46 N., 50.14 W.\" and \"We have struck an iceberg.\" Olympic was 505 "
     "miles away.", ["olympic"]),
    ("birma-who", 14, "23:12", "Q1SBA", "Q1DFT",
     "WHO IS MGY?",
     {}, "Gist: Birma asked who MGY was. Time uncertain: Birma's log does not fit the other logs' times.",
     ["birma"]),
    ("birma-who-reply", 14, "23:13", "Q1DFT", "Q1SBA",
     "MGY IS THE NEW WHITE STAR LINER TITANIC",
     {}, "Gist: Frankfurt told Birma that MGY was the new White Star liner Titanic.", ["birma"]),
    ("birma-coming", 14, "23:15", "Q1SBA", "Q1MGY",
     "WE ARE 100 MILES FROM YOU. STEAMING 14 KNOTS. WILL BE UP AT 6.30. OUR POSITION 40 48N 52 13W",
     {}, "Gist from Birma's log: 100 miles away, 14 knots, arriving 6:30, position 40°48'N 52°13'W. Time "
     "uncertain.", ["birma"]),
    ("birma-ok", 14, "23:17", "Q1MGY", "Q1SBA",
     "OK OM",
     {}, "Birma's log: Phillips replied \"OK OM\".", ["birma"]),
    ("boats-ready", 14, "23:20", "Q1MGY", "Q1MKC",
     "CAPT SAYS GET YOUR BOATS READY. GOING DOWN FAST AT THE HEAD. WHAT IS YOUR POSITION?",
     {}, "Mount Temple, 11:20 p.m.: \"Going down fast at the head.\" Olympic's log: asked Olympic to get boats "
     "ready and asked her position.", ["mt", "olympic", "halpern"]),
    ("baltic-coming", 14, "23:24", "Q1MBC", "Q1MGY",
     "WE ARE COMING TO YOUR ASSISTANCE",
     {}, "Gist: Baltic was making for Titanic.", ["halpern"]),
    ("dft-captain", 14, "23:25", "Q1DFT", "Q1MGY",
     "OUR CAPTAIN WILL GO FOR YOU",
     {}, "Mount Temple, 11:25 p.m.: Frankfurt says her captain will go to Titanic.", ["mt"]),
    ("cr-virginian", 14, "23:25", "Q1MCE", "Q1MGN",
     "TITANIC SENDING CQD. STRUCK ICEBERG. POSITION 41 46N 50 14W. PLEASE INFORM YOUR CAPTAIN AT ONCE",
     {}, "Cape Race, 11:25 p.m.: contact with Virginian, gave her all the information and asked her to inform "
     "her captain immediately.", ["caperace"]),
    ("virginian-ok", 14, "23:27", "Q1MGN", "Q1MCE",
     "OK",
     {}, "Cape Race log: \"OK.\"", ["caperace"]),
    ("call-baltic", 14, "23:27", "Q1MGY", "Q1MBC",
     "CQD. REQUIRE ASSISTANCE",
     {}, "Mount Temple, 11:27 p.m.: Titanic calling Baltic, and CQD.", ["mt"]),
    ("virginian-going", 14, "23:30", "Q1MGN", "Q1MCE",
     "GOING TO ASSIST TITANIC. WE ARE 170 MILES NORTH OF HER",
     {}, "Gist: Virginian going to assist, 170 miles north of the CQD position. Cape Race logged this at "
     "11:55 p.m.; Halpern dates it 11:30 from Virginian's log.", ["halpern", "caperace"]),
    ("olympic-southerly", 14, "23:35", "Q1MKC", "Q1MGY",
     "OUR POSITION 4.24 AM GMT 40 52N 61 18W. ARE YOU STEERING SOUTHERLY TO MEET US? HADDOCK",
     {}, "Olympic's log, 11:35 p.m.: position 40.52 N, 61.18 W at 4.24 a.m. G.M.T.; asked whether Titanic was "
     "steering south to meet her. Signed Haddock.", ["olympic"]),
    ("women-boats", 14, "23:37", "Q1MGY", "Q1MKC",
     "WE ARE PUTTING THE WOMEN OFF IN THE BOATS",
     {}, "Cape Race, 11:36 p.m.: \"We are putting women off in boats.\" Olympic logged it at 11:40.",
     ["caperace", "olympic", "halpern"]),
    ("engine-room", 14, "23:41", "Q1MGY", "@ALLCALL",
     "CQD. ENGINE ROOM GETTING FLOODED",
     {}, "Mount Temple, 11:41 p.m.: engine room flooded. Baltic heard \"engine room getting flooded\".",
     ["mt", "halpern"]),
    ("weather-q", 14, "23:43", "Q1MKC", "Q1MGY",
     "WHAT WEATHER HAVE YOU HAD?",
     {}, "Gist: Olympic asked about the weather.", ["olympic", "mt"]),
    ("weather-a", 14, "23:44", "Q1MGY", "Q1MKC",
     "CLEAR AND CALM",
     {}, "\"Clear and calm.\"", ["olympic", "halpern"]),
    ("any-boats", 14, "23:45", "Q1DFT", "Q1MGY",
     "ARE THERE ANY BOATS AROUND YOU ALREADY?",
     {}, "Mount Temple, 11:45 p.m.: logged as from \"D.K.F.\", a call not in her key; Halpern attributes it to "
     "Frankfurt (DFT). No reply recorded.", ["mt", "halpern"]),
    ("boilers", 14, "23:47", "Q1MKC", "Q1MGY",
     "AM LIGHTING UP ALL POSSIBLE BOILERS AS FAST AS CAN. HADDOCK",
     {}, "Olympic's log, 11:50 p.m.: all possible boilers being lit. Mount Temple heard it at 11:47.",
     ["olympic", "mt"]),
    ("baltic-243", 14, "23:47", "Q1MBC", "Q1MGY",
     "WE ARE 243 MILES EAST OF YOU AND RUSHING TO YOU",
     {}, "Gist: Baltic 243 miles east and coming. No reply.", ["halpern"]),
    ("rd", 14, "23:49", "Q1MGY", "Q1MKC",
     "RR",
     {}, "Mount Temple, 11:47 p.m.: Titanic acknowledged Olympic (\"Rd\"). The last Titanic signals Mount "
     "Temple heard.", ["mt"]),
    ("cannot-last", 14, "23:53", "Q1MGY", "@ALLCALL",
     "ALL STATIONS. WOMEN AND CHILDREN IN BOATS. CANNOT LAST MUCH LONGER",
     {"snr": 0}, "Birma's log: a CQ to all stations, women and children in boats, cannot last much longer. The "
     "last Titanic call Birma noted.", ["birma", "halpern"]),
    ("boilers-full", 14, "23:55", "Q1MGY", "Q1MPA",
     "COME AS QUICKLY AS POSSIBLE OM. ENGINE ROOM FILLING UP TO THE BOILERS",
     {"snr": -2}, "Cottam, British inquiry: \"Come as quickly as possible; our engine room is filling up to the "
     "boilers.\" Senate: \"She is taking water, and it is up to the boilers.\" 11:55 New York time \"by the clock\"; "
     "the last message Carpathia heard.", ["cottam_bi", "cottam_us"]),
    ("dft-matter", 14, "23:58", "Q1DFT", "Q1MGY",
     "WHAT IS THE MATTER WITH U?",
     {}, "Halpern: Frankfurt calls Titanic again. The wording follows Bride's later account.", ["halpern"]),
    ("you-fool", 14, "23:59", "Q1MGY", "Q1DFT",
     "YOU FOOL. STAND BY AND KEEP OUT",
     {"snr": -6}, "Per Bride's later account, Phillips told Frankfurt to keep out of it and stand by. The exact "
     "words are only known from Bride; versions differ.", ["halpern"]),
    ("last-cqd", 15, "00:05", "Q1MGY", "@ALLCALL",
     "CQD CQD SOS SOS. POSITION 41 46N 50 14W",
     {"snr": -18, "lostFrames": [3]}, "Halpern: last CQD sent by Phillips, about 00:05 New York time; no "
     "answers. Power was failing.", ["halpern"]),
    ("faint", 15, "00:10", "Q1MGY", "@ALLCALL",
     "CQD CQD",
     {"snr": -24, "lostFrames": [2]}, "Virginian heard Titanic faintly, power greatly reduced (about 00:10).",
     ["halpern"]),
    ("olympic-call", 15, "00:10:40", "Q1MKC", "Q1MGY",
     "PSE REPLY",
     {}, "Mount Temple, 12:10 a.m.: Olympic, Frankfurt and Baltic all call Titanic. No reply. Reconstructed "
     "wording.", ["mt"]),
    ("dft-call", 15, "00:11:20", "Q1DFT", "Q1MGY",
     "PSE REPLY",
     {}, "Mount Temple, 12:10 a.m.", ["mt"]),
    ("baltic-call", 15, "00:12", "Q1MBC", "Q1MGY",
     "PSE REPLY",
     {}, "Mount Temple, 12:10 a.m.", ["mt"]),
    ("vv", 15, "00:20", "Q1MGY", None,
     "V V",
     {"snr": -26}, "Virginian heard two faint V's, about 00:20. Whether this was Titanic is not certain.",
     ["halpern"]),
    ("birma-70", 15, "00:25", "Q1SBA", "Q1DFT",
     "WE ARE 70 MILES FROM TITANIC",
     {}, "Mount Temple, 12:25 a.m.: Birma says she is 70 miles from Titanic.", ["mt"]),

    # --- After the sinking -------------------------------------------------------------------
    ("rockets", 15, "01:25", "Q1MPA", "Q1MGY",
     "IF YOU ARE THERE WE ARE FIRING ROCKETS",
     {}, "Mount Temple, 1:25 a.m.: Carpathia firing rockets in case Titanic is near.", ["mt", "halpern"]),
    ("carpathia-call-1", 15, "01:40", "Q1MPA", "Q1MGY",
     "PSE REPLY",
     {}, "Mount Temple, 1:40 a.m.: Carpathia calls Titanic. Reconstructed wording.", ["mt"]),
    ("birma-50", 15, "01:58", "Q1SBA", "Q1MGY",
     "STEAMING FULL SPEED FOR YOU. SHALL ARRIVE ABOUT 6 AM. HOPE YOU ARE SAFE. WE ARE ONLY 50 MILES NOW",
     {}, "Mount Temple, 1:58 a.m.: Birma thinks she hears Titanic: full speed, arriving about 6 a.m., hopes "
     "Titanic is safe, about 50 miles away.", ["mt", "halpern"]),
    ("carpathia-call-2", 15, "02:00", "Q1MPA", "Q1MGY",
     "PSE REPLY",
     {}, "Mount Temple, 2:00 a.m.", ["mt"]),
    ("birma-55", 15, "02:15", "Q1SBA", "Q1MGN",
     "WE ARE 55 MILES AWAY. HAVE HEARD NOTHING",
     {}, "Gist: Virginian and Birma; Birma 55 miles away and has heard nothing.", ["halpern"]),
    ("birma-30", 15, "03:24", "Q1SBA", "Q1DFT",
     "WE ARE 30 MILES FROM DISTRESS POSITION",
     {}, "Gist: Birma 30 miles from Titanic's distress position.", ["halpern"]),
    ("evans-cq", 15, "03:25", "Q1MWL", "@ALLCALL",
     "CQ GN42",
     {}, "Mount Temple, 3:25 a.m.: Californian calls. Evans called CQ after being woken.", ["mt", "evans_bi"]),
    ("evans-matter", 15, "03:26", "Q1MWL", "@ALLCALL",
     "WHAT IS THE MATTER? WE HEAR A SHIP FIRED ROCKETS IN THE NIGHT",
     {}, "Reconstructed: Evans was asked to find out what the rockets had been.", ["evans_us", "evans_bi"]),
    ("mt-tells", 15, "03:28", "Q1MLQ", "Q1MWL",
     "DO YOU KNOW TITANIC HAS STRUCK AN ICEBERG AND SHE IS SINKING. POSITION 41 46N 50 14W",
     {}, "Evans, British inquiry: \"Do you know the 'Titanic' has struck an iceberg, and she is sinking\". "
     "Mount Temple's log: replied and sent Titanic's position.", ["evans_bi", "mt"]),
    ("dft-sunk", 15, "03:40", "Q1DFT", "Q1MWL",
     "TITANIC HAS SUNK. SAME POSITION 41 46N 50 14W",
     {}, "Evans, Senate: \"He simply told me the Titanic had sunk.\" Mount Temple, 3:40 a.m.: Frankfurt sends "
     "Californian the same position.", ["evans_us", "mt"]),
    ("virginian-calls", 15, "04:00", "Q1MGN", "Q1MWL",
     "HAVE YOU HEARD ABOUT TITANIC?",
     {}, "Reconstructed: Mount Temple, 4:00 a.m., Californian working Virginian.", ["mt", "evans_us"]),
    ("evans-yes", 15, "04:01", "Q1MWL", "Q1MGN",
     "YES THE FRANKFURT HAS JUST TOLD ME",
     {}, "Evans: \"Yes, the Frankfurt has just told me.\"", ["evans_us"]),
    ("gambell", 15, "04:15", "Q1MGN", "Q1MWL",
     "TITANIC STRUCK BERG. WANTS ASSISTANCE URGENTLY. SHIP SINKING. PASSENGERS IN BOATS. HER POSITION 41 46N 50 14W. GAMBELL COMMANDER",
     {}, "Gist: Virginian's Captain Gambell to Californian: Titanic struck an iceberg, sinking, passengers in "
     "boats, at 41.46N 50.14W. 5:45 a.m. Virginian time, 4:15 New York time.", ["halpern"]),
    ("mwl-birma", 15, "04:28", "Q1MWL", "Q1SBA",
     "WE ARE 15 MILES FROM POSITION GIVEN BY TITANIC",
     {}, "Birma's log, 6:00 her time: Californian 15 miles from Titanic's position; Birma 22 miles.", ["birma"]),
    ("birma-22", 15, "04:30", "Q1SBA", "Q1MWL",
     "WE ARE 22 MILES",
     {}, "Birma's log.", ["birma"]),
    ("mwl-mt", 15, "05:20", "Q1MWL", "Q1MLQ",
     "WHAT IS YOUR POSITION?",
     {}, "Mount Temple, 5:20 a.m.: Californian asks Mount Temple's position.", ["mt"]),
    ("mt-close", 15, "05:21", "Q1MLQ", "Q1MWL",
     "WE ARE VERY CLOSE TO YOU",
     {}, "Mount Temple's log: \"very close\".", ["mt"]),
    ("twenty-boats", 15, "06:45", "Q1MPA", "@ALLCALL",
     "HAVE RESCUED 20 BOATLOADS",
     {}, "Mount Temple, 6:45 a.m.: Carpathia reports 20 boatloads rescued.", ["mt"]),
    ("carpathia-baltic", 15, "07:10", "Q1MPA", "Q1MBC",
     "AM PROCEEDING HALIFAX OR NEW YORK FULL SPEED. YOU HAD BETTER PROCEED TO LIVERPOOL. HAVE ABOUT 800 PASSENGERS ON BOARD",
     {}, "Gist: Carpathia heading for Halifax or New York at full speed with about 800 aboard; Baltic should go "
     "on to Liverpool.", ["halpern"]),
    ("baltic-mwl", 15, "07:30", "Q1MBC", "Q1MWL",
     "STAND BY AT ONCE. YOU HAVE BEEN INSTRUCTED FREQUENTLY. BALFOUR INSPECTOR",
     {}, "Mount Temple, 7:30 a.m.: Baltic tells Californian to stand by, noting she has been told to "
     "frequently; signed by Balfour, a Marconi inspector. Halpern reads it as an order to keep watch.",
     ["mt", "halpern"]),
    ("nothing-more", 15, "07:40", "Q1MPA", "@ALLCALL",
     "NO NEED FOR CALIFORNIAN TO STAND BY. NOTHING MORE CAN BE DONE",
     {}, "Mount Temple, 7:40 a.m.: Carpathia (CQ): no need to stand by, nothing more can be done.",
     ["mt", "halpern"]),
    ("olympic-ismay", 15, "07:45", "Q1MKC", None,
     "ISMAY NEW YORK VIA SABLE ISLAND. SINCE MIDNIGHT TITANIC POSITION 41 46N 50 14W. HAVE NOT BEEN ABLE TO "
     "COMMUNICATE SINCE. WE ARE 310 MILES FROM HER UNDER FULL POWER. WILL REPORT ANY NEWS. HADDOCK",
     {}, "Olympic's log, 7:45 a.m., to Ismay in New York through Sable Island: Titanic last at 41.46 N, 50.14 W "
     "at midnight, no contact since, Olympic 310 miles away under full power.", ["olympic", "haddock2"]),
    ("mesaba-olympic", 15, "10:12", "Q1MMU", "Q1MKC",
     "NO NEWS OF TITANIC. HEAVY PACK ICE AND GREAT NUMBER LARGE ICEBERGS 42N TO 41 25N 49W TO 50 35W. WEATHER FINE CLEAR. CLARK",
     {}, "Olympic's log, 10:12 a.m.: Mesaba has no Titanic news; heavy pack ice and many icebergs between lat. "
     "42 and 41.25 N, long. 49 and 50.35 W. Signed Clark.", ["olympic"]),
    ("olympic-parisian", 15, "10:25", "Q1MKC", None,
     "ISMAY NEW YORK. PARISIAN REPORTS CARPATHIA IN ATTENDANCE AND PICKED UP 20 BOATS OF PASSENGERS. BALTIC "
     "RETURNING. POSITION NOT GIVEN. HADDOCK",
     {}, "Olympic's log, 10:25 a.m.: relays Parisian's report that Carpathia is attending, 20 boats picked up, "
     "Baltic returning. Parisian did not know whether Titanic had sunk.", ["olympic"]),
    ("olympic-news", 15, "14:00", "Q1MKC", "Q1MPA",
     "ANY NEWS OF TITANIC?",
     {}, "Gist: Olympic asks Carpathia for news, 2:00 p.m.", ["haddock1"]),
    ("patience", 15, "14:01", "Q1MPA", "Q1MKC",
     "I CAN NOT DO EVERYTHING AT ONCE. PATIENCE PLEASE",
     {}, "\"I can not do everything at once. Patience, please.\"", ["haddock1"]),
    ("loss-report", 15, "14:10", "Q1MPA", "Q1MKC",
     "REACHED FIELD ICE ABOUT 25 MILES LONG AT DAYBREAK. FOUND WRECKAGE AND BOATS. ABOUT 670 SOULS SAVED. TITANIC "
     "SANK IN ABOUT 2 HOURS. CAPTAIN AND ALL ENGINEERS LOST. ISMAY ON BOARD",
     {}, "Gist of Carpathia's report as Haddock recalled it; its time is not given (shown here just after the "
     "2:00 p.m. exchange).", ["haddock1"]),
    ("olympic-meet", 15, "14:35", "Q1MKC", "Q1MPA",
     "OUR POSITION 7.12 PM GMT 41 17N 53 53W. SHALL I MEET YOU AND WHERE? HADDOCK",
     {}, "2:35 p.m.: Olympic's position 41.17 N, 53.53 W at 7.12 p.m. G.M.T.; should she meet Carpathia, and "
     "where?", ["haddock1"]),
    ("carpathia-course", 15, "15:15", "Q1MPA", "Q1MKC",
     "7.30 PM GMT 41 15N 51 45W. STEERING S 87 W TRUE. RETURNING TO NEW YORK WITH TITANIC PASSENGERS. ROSTRON",
     {}, "3:15 p.m.: Carpathia at 41.15 N, 51.45 W at 7.30 G.M.T., steering south 87 west true, returning to New "
     "York.", ["haddock1"]),
    ("no-transfer", 15, "15:25", "Q1MPA", "Q1MKC",
     "TO CAPT OLYMPIC. MR ISMAY ORDERS OLYMPIC NOT TO BE SEEN BY CARPATHIA. NO TRANSFER TO TAKE PLACE. ROSTRON",
     {}, "\"To Captain 'Olympic.' Mr. Ismay orders 'Olympic' not to be seen by 'Carpathia'; no transfer to take "
     "place.\" Time from Halpern (first sent 3:25 p.m.).", ["cottam_bi", "haddock1", "halpern"]),
    ("olympic-search", 15, "15:35", "Q1MKC", "Q1MPA",
     "IS THERE ANY HOPE OF SEARCHING TITANIC POSITION AT DAYBREAK? AGREE NOT TO MEET. WILL KEEP ON PRESENT COURSE "
     "UNTIL YOU PASS. SHALL I NOTIFY NEW YORK AND LIVERPOOL? HADDOCK",
     {}, "Gist, 3:35 p.m.: any hope of searching at daybreak; agrees not to meet; asks whether to notify New "
     "York and Liverpool.", ["haddock1"]),
    ("confirmed", 15, "16:35", "Q1MKC", "Q1MCE",
     "ISMAY NEW YORK AND LIVERPOOL. CARPATHIA REACHED TITANIC POSITION AT DAYBREAK. FOUND BOATS AND WRECKAGE ONLY. "
     "TITANIC FOUNDERED ABOUT 2.20 AM IN 41 46N 50 14W. ALL HER BOATS ACCOUNTED FOR. ABOUT 675 SOULS SAVED. "
     "NEARLY ALL WOMEN AND CHILDREN. CARPATHIA RETURNING TO NEW YORK. PLEASE INFORM CUNARD. HADDOCK",
     {}, "4:35 p.m., Olympic to Cape Race for Ismay, New York and Liverpool: boats and wreckage only, foundered "
     "about 2.20 a.m. at 41.46 N, 50.14 W, all boats accounted for, about 675 saved. The Senate transcript first "
     "printed the position as 41.16 N, a slip later corrected.", ["haddock1"]),
    ("californian-scene", 15, "16:52", "Q1MWL", "Q1MKC",
     "WE WERE SECOND SHIP ON SCENE. SAW BOXES COATS A FEW EMPTY BOATS AND WHAT LOOKED LIKE OIL",
     {}, "Gist, 4:52 p.m.: Californian tells Olympic she was the second ship at the scene and saw boxes, coats, "
     "a few empty boats and apparent oil.", ["haddock1"]),
]

# ---------------------------------------------------------------------------------------------
# Notes (pop-ups). (after-id or (day, NY time), kind, title, body, sources, pause)
# ---------------------------------------------------------------------------------------------
NOTES = [
    ((14, "07:00:30"), "History", "Sunday 14 April 1912, the North Atlantic",
     "Titanic is on the fifth day of her maiden voyage from Southampton to New York, with about 2,200 people "
     "aboard. Ships report ice ahead all day. Just before midnight her time she strikes an iceberg; she sinks at "
     "about 2:20 in the morning. The messages come from the inquiry records: who sent what, to whom, when, "
     "and from where. A few exchanges the logs only mention are reconstructed, and say so. Wireless was Morse code by spark on long waves, not JS8; here each "
     "message is written as plain JS8 text. Open History and lessons for the record of each message.",
     ["mt", "halpern"], True),
    ((14, "07:01"), "Training", "Reading the scenario",
     "Each ship's callsign is her 1912 call letters behind a Q1: Titanic's MGY is Q1MGY, Carpathia's MPA is "
     "Q1MPA. The clock shows Titanic's ship's time; the logs mostly kept New York time, 2 hours 2 minutes "
     "behind it. The map shows each ship at the 4-character square of the position in the record. The day is "
     "quiet until the evening: use Skip ahead and 60x.",
     ["calls", "halpern"], False),
    ("caronia", "History", "The first ice warning",
     "Caronia's warning of bergs, growlers and field ice reached Titanic at 9 a.m. her time. Captain Smith "
     "acknowledged it, and Second Officer Lightoller later testified that the Master showed it to him around "
     "12:45 p.m. It was the first of at least six warnings that day.",
     ["bi_ice"], False),
    ("noordam", "Training", "Relays in 1912",
     "Ships passed messages on for each other, as JS8 stations relay today: Noordam's ice report reached "
     "Titanic through Caronia. A wireless set's range was a few hundred miles by day, more at night.",
     ["halpern"], False),
    ((14, "11:47"), "History", "Amerika's warning, never delivered",
     "About now (1:45 p.m. Titanic time) Titanic copies an ice report from the German liner Amerika addressed "
     "to the US Hydrographic Office: two large icebergs at 41°27'N 50°08'W, close to Titanic's route. Phillips "
     "holds it to pass to Cape Race once in range. The British inquiry found it never reached the bridge.",
     ["bi_ice"], False),
    ("baltic", "History", "Baltic's warning goes in a pocket",
     "Smith handed Baltic's warning to Bruce Ismay, White Star's chairman, who showed it to two passengers and "
     "kept it until 7:15 p.m., when the captain asked for it back for the chart room. The British inquiry "
     "called this irregular but found it made no difference to how the ship was navigated.",
     ["bi_ice"], False),
    ("carpathia-tr", "History", "Wireless was a passenger service",
     "Titanic's operators, Jack Phillips (25) and Harold Bride (22), worked for the Marconi Company, not the "
     "White Star Line. Their main job was paid passenger telegrams. Nothing required ice warnings to go to the "
     "bridge first, and nothing required a watch to be kept through the night.",
     ["bi_ice", "shipact"], False),
    ("antillian", "History", "Californian's warning, overheard",
     "Titanic's operators overheard Californian's warning to the Antillian: three large bergs, five miles south "
     "of her. Bride said he took it to the bridge but could not remember which officer he gave it to. By the "
     "collision Titanic had passed about 50 miles west of that ice.",
     ["bi_ice", "evans_us"], False),
    ("mesaba", "Lesson", "The warning that mattered most",
     "Mesaba's report described heavy pack ice and many large icebergs across the area Titanic was about to "
     "enter. The British inquiry found it never reached the captain or any officer: the operator, busy with "
     "passenger traffic for Cape Race, probably put it aside without seeing how important it was. Navigation "
     "warnings had no priority over paid traffic.",
     ["bi_ice"], False),
    ("shut-up", "Lesson", "\"I am working Cape Race\"",
     "Californian was stopped about 20 miles away, so close that her signal was deafening in Phillips's "
     "headphones while he copied faint Cape Race. The two inquiries record his reply differently: the Senate "
     "version is \"Shut up, shut up, I am busy\", the British \"Keep out\". Evans listened on, then turned in. "
     "Californian had one operator.",
     ["evans_us", "evans_bi"], False),
    ((14, "21:38"), "History", "11:40 p.m.: the iceberg",
     "At 11:40 p.m. ship's time Titanic strikes an iceberg on her starboard bow. The traffic to Cape Race goes "
     "on for a while: nobody in the wireless room knows yet how bad it is.",
     ["bride_us", "halpern"], True),
    ((14, "21:45"), "Lesson", "Californian's operator turns in",
     "Evans heard Titanic still working Cape Race at 11:25 p.m. Californian time and put his headphones down "
     "at 11:30 or 11:35 (the two inquiries differ), then went to bed. Californian had one operator and no rule "
     "said a ship must listen all night. From here on the nearest ship hears nothing.",
     ["evans_us", "evans_bi"], False),
    ((14, "22:12"), "History", "Calling for help",
     "Bride estimated that the captain told them to call for help about ten minutes after the collision; "
     "Fourth Officer Boxhall put the first distress call about 35 minutes after it. The logs, kept in New York "
     "time, put it 47 minutes after on Halpern's conversion. The gap is one reason the ship's time offset is "
     "still argued over.",
     ["bride_us", "halpern"], False),
    ("cqd-1", "History", "CQD and the first position",
     "CQD was the Marconi distress call (CQ, all stations, plus D). The first position sent, 41°44'N 50°24'W, "
     "was corrected within about ten minutes to 41°46'N 50°14'W, worked out by Fourth Officer Boxhall. Both "
     "were dead reckoning, and both were wrong.",
     ["caperace", "natgeo", "halpern"], False),
    ("cottam-2", "History", "Carpathia's lucky call",
     "Cottam, Carpathia's only operator, was about to go to bed and called Titanic only to tell her about "
     "messages waiting at Cape Cod. Carpathia was about 58 miles away. Captain Rostron turned his ship within "
     "minutes and drove her north-west through the ice.",
     ["cottam_bi", "cottam_us", "halpern"], False),
    ((14, "22:43"), "Training", "When the logs disagree",
     "Cape Race logged Titanic giving her position to Californian at 10:43 p.m. Californian's operator was "
     "asleep by then and nothing came of it, so the entry is probably a wrongly identified ship. Times differ "
     "by a few minutes between logs, and log keepers misheard calls (Mount Temple logged a station \"DKF\" "
     "that was probably Frankfurt). Where the records disagree, the notes say so.",
     ["caperace", "mt", "halpern"], False),
    ((14, "22:40:30"), "History", "Mount Temple turns back",
     "Mount Temple, about 49 miles west, reversed course at once. Ice stopped her short of the position in the "
     "night; she arrived after Carpathia.",
     ["mt", "halpern"], False),
    ("sos-1", "History", "SOS",
     "SOS had been the international distress signal since 1908, but Marconi operators still used CQD. Bride "
     "joked to Phillips that he should send SOS: \"it may be your last chance to send it.\" Titanic used both "
     "from here on. JS8-Tactical's Digest flags SOS as an emergency, but not CQD.",
     ["natgeo", "mt"], False),
    ("boats-ready", "Training", "Ambiguous wording",
     "Olympic logged that Titanic asked her to get her boats ready. Most likely Titanic meant her own boats "
     "were being made ready and the message was garbled or misread in the heavy traffic. Short messages copied "
     "under pressure lose meaning.",
     ["olympic", "mt"], False),
    ("you-fool", "Lesson", "Interference",
     "Dozens of ships and Cape Race were now on one wavelength, all calling Titanic and each other. Bride "
     "recalled Phillips telling Frankfurt to keep out. After the disaster the Radio Act of 1912 required every "
     "station to stop sending on hearing a distress signal until the distress traffic was over.",
     ["halpern", "radioact"], False),
    ((15, "00:18"), "History", "2:20 a.m.: Titanic sinks",
     "Titanic sinks at about 2:20 a.m. ship's time. About 1,500 people die; about 710 are saved. Phillips is "
     "among the dead; Bride survives. The wreck, found in 1985, lies at about 41°43'N 49°57'W: about 13 nautical "
     "miles east-south-east of the position she sent, in the next grid square (GN51, not GN41).",
     ["wreck", "halpern"], True),
    ("vv", "Training", "Uncertain signals",
     "Virginian logged faint signals after the last certain Titanic message. Halpern thinks some were a distant "
     "land station. In a scenario, as on the air, a weak unknown signal is not proof of who sent it.",
     ["halpern"], False),
    ("rockets", "Lesson", "Rockets",
     "After midnight, officers on Californian's bridge saw rockets from a ship to the south and reported them "
     "to their captain. Nobody woke the operator: Evans only learned of them when the chief officer woke him "
     "before dawn. Afterwards, rockets at sea were to be read as distress signals only.",
     ["evans_us", "evans_bi", "safety"], False),
    ((15, "02:13"), "History", "The first boat",
     "At about 4:10 a.m. her time Carpathia picks up the first boat, No. 2. Over the next four hours she takes "
     "aboard all the boats that got away.",
     ["halpern"], False),
    ((15, "03:20"), "History", "Californian wakes",
     "Chief Officer Stewart wakes Evans: \"There's a ship been firing rockets. Will you see if you can find "
     "out whether there is anything the matter?\" The first answer he gets tells him Titanic has struck an "
     "iceberg.",
     ["evans_bi"], False),
    ((15, "06:33"), "History", "All the boats aboard",
     "By about 8:30 a.m. her time Carpathia has the last boat aboard. Californian arrives as the rescue ends "
     "and stays to search.",
     ["halpern"], False),
    ("olympic-parisian", "Lesson", "Ashore, nobody knows",
     "Eleven hours after the collision, the news reaching New York is still fragments: a distress call, then "
     "silence, then word of boats picked up. Olympic, 300 miles away, is the main link and still does not know "
     "whether Titanic sank.",
     ["olympic"], False),
    ((15, "12:00"), "Lesson", "False reports",
     "On 15 April a message reached a congressman saying Titanic was heading for Halifax with all passengers "
     "safe. Newspapers ran similar stories. Cottam told the Senate nobody on Carpathia sent any such message; "
     "where it came from was never established.",
     ["upi"], False),
    ("patience", "History", "One operator",
     "Carpathia had one operator. Cottam had been on duty since the night before, with Bride, injured, helping "
     "when he could, and messages poured in from shore, ships and newspapers.",
     ["haddock1", "cottam_us"], False),
    ("confirmed", "History", "Confirmed",
     "Olympic's message to Cape Race is the first clear word ashore that Titanic has sunk with most of her "
     "people. \"About 675\" was early: the British inquiry counted 712 saved, the Senate 705. About 1,500 died.",
     ["haddock1", "safety"], True),
]

BRIEFING = [
    ("The scenario",
     "The wireless traffic of the night RMS Titanic sank, 14-15 April 1912, from the records of the US Senate "
     "and British inquiries: the ships' wireless logs (procès-verbaux), the operators' testimony, and the "
     "British report on the ice messages. It runs from the first ice warning on Sunday morning to the "
     "confirmation of the loss on Monday afternoon, about 34 hours."),
    ("Your station",
     "You are Q0YOU, a listener near Cape Race, Newfoundland. Your receiver hears every ship, which no real "
     "station could that night: each ship heard only part of the traffic, and the record is pieced together "
     "from several logs. You only receive."),
    ("The stations",
     "\n".join(f"{call}: {role}" for call, _letters, _grid, _hz, _snr, role in STATIONS)),
    ("Time",
     "The ships kept different times: each ship's own (apparent) time, New York time, or Greenwich. Most "
     "surviving wireless logs used New York time, and this scenario's events are set from them. The clock "
     "shows Titanic's ship's time, taken as New York time plus 2 hours 2 minutes (UTC-2:58), Samuel Halpern's "
     "reconstruction, which matches Bride's statement that the two clocks in the wireless room were about two "
     "hours apart. On that basis the collision was at 11:40 p.m. ship's time (9:38 p.m. New York) and the first "
     "distress call at 12:27 a.m. (10:25 New York). Other researchers use 1 h 50 min or 1 h 33 min, which "
     "moves ship's times by up to half an hour. Times in the logs are also only as good as each operator's "
     "clock, and some logs (Birma's) do not fit the others."),
    ("Positions",
     "Titanic's distress calls gave 41°46'N 50°14'W. The wreck lies about 13 nautical miles east-south-east of "
     "that. The map uses 4-character grid squares (about 110 by 150 km here), so a ship's dot shows only "
     "roughly where she was. Where no position is recorded, a ship has no dot."),
    ("What is reconstructed",
     "Every station, time and position is from the record. The text of each message is rendered as plain JS8 "
     "text: abbreviations spelled out, positions written as 41 46N 50 14W, signatures kept. Where a log only "
     "says that two ships exchanged traffic, the message is reconstructed and the record says so. Passenger "
     "telegrams are shown as placeholders: their texts were private and are not reproduced. The original "
     "wording of every message, and its source, is under \"Message by message\" below the lessons."),
]

DEBRIEF = [
    ("Lessons learned",
     "Navigation warnings need priority. At least six ice warnings reached Titanic that day; the two that "
     "described the ice ahead most closely (Amerika's and Mesaba's) never reached the bridge.\n"
     "Someone has to be listening. The nearest ship, Californian, had one operator, and he had gone to bed 30 "
     "minutes before the distress call. Her officers saw rockets and nobody woke him.\n"
     "A position is only as good as its fix. Titanic's dead-reckoning position was about 13 miles out. "
     "Carpathia found the boats anyway, because Rostron steered for the position and kept looking.\n"
     "Distress traffic needs discipline. Many stations calling at once made it harder for Titanic to hear the "
     "ships coming to help.\n"
     "Ashore, silence filled with rumours. A false report that everyone was safe ran for hours."),
    ("The rules that followed",
     "United States: the amendment of 23 July 1912 to the Wireless Ship Act required ships carrying 50 or more "
     "people to have two operators keeping a continuous watch, and auxiliary power for the radio. The Radio "
     "Act of 1912 (signed 13 August, in force 13 December 1912) licensed stations, set the 300 and 600 metre "
     "wavelengths for ships, made SOS (three dots, three dashes, three dots) the distress signal, gave distress "
     "traffic absolute priority, required other stations to stop sending until it was over, limited private "
     "stations such as amateurs to 200 metres or shorter, and punished false distress calls.\n"
     "International: the London Radiotelegraph Convention (5 July 1912) and the first Safety of Life at Sea "
     "convention (January 1914), which also set up the International Ice Patrol."),
    ("The record and its gaps",
     "The main records are the wireless logs entered at the inquiries (Mount Temple's and Olympic's here), "
     "Cape Race's log, and the operators' testimony, given days or weeks later. They disagree on minutes, "
     "sometimes on words. Halpern's chronology, built from the logs, is the backbone of the timing here."),
]


def build():
    stations = []
    for call, _letters, grid, hz, snr, role in STATIONS:
        s = {"call": call, "role": role, "hz": hz, "snr": snr, "speed": "fast"}
        if grid:
            s["grid"] = grid
        stations.append(s)

    events = []
    log_lines = []
    for tid, day, clock, frm, to, text, extra, wording, srcs in TX:
        e = {"time": nyt(day, clock), "id": tid, "from": frm}
        if to:
            e["to"] = to
        e["text"] = text
        e.update(extra)
        events.append(e)
        cites = ", ".join(str(SRC[s]) for s in srcs)
        letters = next(st[1] for st in STATIONS if st[0] == frm)
        dest = to or "free text"
        if to and to.startswith("Q1"):
            dest = next(st[1] for st in STATIONS if st[0] == to)
        log_lines.append((day, clock, f"{day} Apr {clock} NY. {letters} to {dest}: {text}\n{wording} "
                                       f"(sources {cites})"))

    for where, kind, title, body, srcs, pause in NOTES:
        e = {"after": where} if isinstance(where, str) else {"time": nyt(*where)}
        note = {"kind": kind, "title": title, "body": body, "sources": [SRC[s] for s in srcs]}
        if pause:
            note["pause"] = True
        e["note"] = note
        events.append(e)

    log_lines.sort(key=lambda x: (x[0], x[1]))
    debrief = [{"title": t, "body": b} for t, b in DEBRIEF]
    debrief.append({"title": "Message by message",
                    "body": "Each message as shown, then the record: a quotation where the wording survives, a gist (a close "
                            "paraphrase of the log entry), or \"Reconstructed\". Times are New York time. Source numbers "
                            "are positions in the list of sources, 0 first.\n\n"
                            + "\n\n".join(line for _d, _c, line in log_lines)})

    return {
        "format": 1,
        "id": "titanic-1912",
        "title": "Titanic, 14-15 April 1912: the wireless traffic",
        "kind": "historical",
        "summary": "The ice warnings, the distress calls and the rescue, message by message from the inquiry "
                   "records, as JS8 traffic between the ships that heard Titanic. About 34 hours; most of the "
                   "traffic is between 11:30 p.m. and 2:30 a.m. ship's time.",
        "disclaimer": "This is a training scenario built from the historical record of the Titanic disaster. "
                      "The ships, stations, times and positions are real and come from the US Senate and "
                      "British inquiries and the ships' wireless logs. In 1912 the messages went by spark "
                      "Morse code on long waves; here they are rendered as JS8 text, with each ship's 1912 call "
                      "letters behind a Q1 prefix. Some exchanges the logs only mention are reconstructed, and "
                      "passenger telegrams are placeholders. Times are converted from the logs and uncertain by "
                      "minutes; ship's time is a reconstruction. About 1,500 people died that night.",
        "start": {"utc": "1912-04-14T12:00:00Z", "timeZone": SHIP_TIME},
        "operator": {"call": OPERATOR[0], "grid": OPERATOR[1]},
        "dialHz": 7078000,
        "stations": stations,
        "briefing": [{"title": t, "body": b} for t, b in BRIEFING],
        "debrief": debrief,
        "sources": [dict({"title": t, "url": u}, **({"note": n} if n else {})) for _k, t, u, n in SOURCES],
        "events": events,
    }


if __name__ == "__main__":
    OUT.write_text(json.dumps(build(), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)}")
