#!/usr/bin/env python3
"""Tests for scripts/privacy-check.py. Run: python3 scripts/test_privacy_check.py

The examples that must be caught are put together at run time (CALL = "K" + "7XYZ"), so this file
itself passes the check it tests.
"""
import importlib.util
import os
import pathlib
import subprocess
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("privacy_check", HERE / "privacy-check.py")
pc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pc)

OK = {"K1ABC", "FN31PR", "51.4771", "-0.0015", "18SUJ23470648"}
CALL = "K" + "7XYZ"  # not a listed placeholder


def problems(text, fixtures=True):
    return pc.check("t", text, OK, fixtures=fixtures)


class Callsigns(unittest.TestCase):
    def test_listed_and_q_prefix_pass(self):
        self.assertEqual(problems("K1ABC: Q1ABC Q9NOZ SNR -10"), [])

    def test_unlisted_fails_without_naming_it(self):
        p = problems(f"heard {CALL} at -12")
        self.assertEqual(len(p), 1)
        self.assertNotIn(CALL, p[0])
        self.assertTrue(p[0].startswith("t:1: "))

    def test_underscore_is_a_boundary(self):
        self.assertTrue(problems(f"val CALL_{CALL} = 1"))

    def test_digit_two_letter_prefix(self):
        self.assertTrue(problems("3DA" + "0XY"))

    def test_full_width_and_invisible_characters(self):
        full = "".join(chr(ord(c) + 0xFEE0) for c in CALL)
        self.assertTrue(problems(full))
        self.assertTrue(problems(CALL[:2] + "\u200b" + CALL[2:]))

    def test_colours_and_words_pass(self):
        self.assertEqual(problems("#E4DCFF HEARTBEAT SNR K1ABCD9"), [])


class Locations(unittest.TestCase):
    def test_grids(self):
        self.assertEqual(problems("GRID FN31 and FN31PR"), [])
        self.assertTrue(problems("GRID " + "EM48" + "ab"))
        self.assertTrue(problems("GRID " + "em48" + "ab12"))

    def test_latitude_longitude(self):
        self.assertEqual(problems("at 51.4771, -0.0015"), [])
        self.assertTrue(problems("at 36.1" + "234, -86.7" + "890"))
        self.assertTrue(problems("geo:36.12" + "345,-86.78901"))
        self.assertEqual(problems("bands 7.0780,14.0780 and 3.5686, 1.8366"), [])
        self.assertEqual(problems("version 1.2, ratio 0.5"), [])

    def test_mgrs(self):
        self.assertEqual(problems("18S UJ 2347 0648"), [])
        self.assertEqual(problems("18S UJ 23 06"), [])  # 10 km: coarser than a grid square
        self.assertTrue(problems("16S EG " + "1234 5679"))
        self.assertTrue(problems("16SEG" + "12345679"))
        self.assertTrue(problems("16S EG " + "12345 67891"))


class Addresses(unittest.TestCase):
    def test_ipv4(self):
        self.assertEqual(problems("192.0.2.10 10.0.0.1 127.0.0.1 192.168.1.20 version 1.2.3"), [])
        self.assertTrue(problems("rigctld at " + "8.8" + ".4.4:4532"))
        self.assertTrue(problems("http://" + "8.8" + ".4.4/"))
        self.assertEqual(problems("Bumps sqlite-jdbc from 3.41.2.2 to 3.42.0.0, version 4.1.1.4, "
                                  "org.xerial:sqlite-jdbc:3.41.2.2, v3.41.2.2, x@3.41.2.2"), [])

    def test_ipv6(self):
        self.assertEqual(problems("2001:db8::1 fe80::1 ::1 std::vector::push_back a[3::4]"), [])
        self.assertTrue(problems("peer " + "2606:4700" + ":4700::1111"))

    def test_home_paths(self):
        self.assertEqual(problems("/home/runner/work /Users/you/x $HOME /home/$USER"), [])
        self.assertTrue(problems("/home/" + "jsmith/radio"))
        self.assertTrue(problems("C:\\Users\\" + "jsmith\\AppData"))


class LogLines(unittest.TestCase):
    LINE = " 12:00:00.123  1234  5678 I/JS8Engine: decoded"

    def test_logcat(self):
        self.assertEqual(problems("01-01" + self.LINE), [])
        self.assertTrue(problems("01-01" + self.LINE, fixtures=False))
        self.assertTrue(problems("11-30" + self.LINE))

    def test_fixture_paths(self):
        for path in ("android/app/src/test/java/X.kt", "docs/guide.md", "scripts/test_x.py",
                     "android/app/src/androidTest/java/Y.kt", "tools/x_test.cpp", "a/FooTest.kt"):
            self.assertTrue(pc.FIXTURE_PATH.search(path), path)
        for path in ("android/app/src/main/java/X.kt", "README.md", "scripts/privacy-check.py"):
            self.assertFalse(pc.FIXTURE_PATH.search(path), path)

    def test_js8call_logs(self):
        self.assertEqual(problems("2000-01-01 00:00:00 - (1500) - K1ABC: HB"), [])
        self.assertTrue(problems("2026-11-30 01:02:03" + " - (1500) - K1ABC: HB"))
        self.assertTrue(problems("2026-11-30 01:02:03" + "\t7.078000\t1500\t-10\tK1ABC: HB"))
        self.assertEqual(problems("Released 2026-11-30 12:00:00 UTC"), [])


class AiLinks(unittest.TestCase):
    def test_caught(self):
        for link in ("https://claude" + ".ai/code/session_" + "01abcdefghijk",
                     "claude" + ".ai/chat/1234", "claude" + ".ai/share/abcd",
                     "Claude" + "-Session: x",
                     "https://chat" + "gpt.com/share/abc", "https://gemini" + ".google.com/share/abc",
                     "https://g.co/gemini" + "/share/abc", "https://www.perplexity" + ".ai/search/abc"):
            self.assertTrue(problems(link), link)

    def test_attribution_footer_passes(self):
        self.assertEqual(problems("Generated with [Claude Code](https://claude.com/claude-code)\n"
                                  "Co-Authored-By: Claude <noreply@anthropic.com>"), [])


def git(cwd, *args):
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.com", *args], cwd=cwd,
                   check=True, capture_output=True)


class Changes(unittest.TestCase):
    """--lists and --diff, against a throwaway repository."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.dir.name)
        (self.root / "scripts").mkdir()
        (self.root / pc.ALLOWLIST).write_text("# placeholders\nK1ABC\n")
        (self.root / pc.THIRD_PARTY_LIST).write_text("# upstream\nupstream.cpp\n")
        (self.root / "upstream.cpp").write_text("// credits\nint a;\n")
        git(self.root, "init", "-q")
        git(self.root, "add", "-A")
        git(self.root, "commit", "-qm", "base")
        self.saved, pc.ROOT = pc.ROOT, self.root

    def tearDown(self):
        pc.ROOT = self.saved
        self.dir.cleanup()

    def test_q_prefix_needs_no_review(self):
        (self.root / pc.ALLOWLIST).write_text("# placeholders\nK1ABC Q1ABC\n")
        self.assertEqual(pc.check_lists("HEAD"), [])

    def test_other_additions_need_review(self):
        (self.root / pc.ALLOWLIST).write_text("# placeholders\nK1ABC " + CALL + "\n")
        (self.root / pc.THIRD_PARTY_LIST).write_text("# upstream\nupstream.cpp\nmine.kt\n")
        p = pc.check_lists("HEAD")
        self.assertEqual(len(p), 2)
        self.assertFalse(any(CALL in x for x in p))

    def test_removals_pass(self):
        (self.root / pc.THIRD_PARTY_LIST).write_text("# upstream\n")
        self.assertEqual(pc.check_lists("HEAD"), [])

    def test_lines_added_to_third_party_files(self):
        (self.root / "upstream.cpp").write_text("// credits\nint a;\n// heard " + CALL + "\n")
        (self.root / "own.cpp").write_text("// heard " + CALL + "\n")  # the tree check's job
        git(self.root, "add", "-A")
        git(self.root, "commit", "-qm", "change")
        self.assertEqual([p.split(": ")[0] for p in pc.check_diff(OK, "HEAD~1", "HEAD")], ["upstream.cpp:3"])

    def test_tree_skips_third_party(self):
        (self.root / "upstream.cpp").write_text("// " + CALL + "\n")
        (self.root / "own.cpp").write_text("// " + CALL + "\n")
        git(self.root, "add", "-A")
        self.assertEqual([p.split(": ")[0] for p in pc.check_tree(OK)], ["own.cpp:1"])


if __name__ == "__main__":
    os.environ.setdefault("GIT_CONFIG_NOSYSTEM", "1")
    unittest.main(verbosity=1)
