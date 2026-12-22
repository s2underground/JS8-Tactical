# Third-party notices

Most third-party components are listed under "Licence and credits" in the [README](README.md), with
their licences in their own source trees. This file keeps notices that the licence of code adapted
into this repository asks to be reproduced.

## GPS UTC Clock + WWV Decoder

The WWV / WWVH decoder in `android/app/src/main/java/com/js8call/example/wwv/` (`WwvDecoder.kt`,
`WwvSignal.kt`) and its test simulator and tests in `android/app/src/test/java/com/js8call/example/wwv/`
are adapted (ported from Dart to Kotlin) from
[GPS UTC Clock + WWV Decoder](https://github.com/doodlecomms/gps_utc_clock) by doodlecomms. The CHU
decoder and other changes made for JS8-Tactical are under the GNU GPL v3, like the rest of the project.

```
MIT License

Copyright (c) 2026 Robert Russo

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
