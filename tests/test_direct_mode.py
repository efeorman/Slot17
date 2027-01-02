"""The direct-mode synchronisation burst (EN 300 396-2), on generated bursts; no radio."""
import sys
from pathlib import Path
import unittest
from unittest.mock import patch


sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "p0"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import autocal
import examine
import phy
from test_phy import fixture


def run(*args, **kw):
    bb, fs = fixture(*args, **kw)
    return phy.analyse(bb, fs, *examine.find_bursts(bb, fs))


def matched(result):
    return [b for b in result["bursts"] if b["accepted"]]


class DirectModeTests(unittest.TestCase):
    def test_off_until_recordings_have_been_examined_but_the_scores_are_kept(self):
        self.assertFalse(phy.DIRECT_MODE)
        result = run("dsb", 20, 1)
        self.assertFalse(result["accepted"])
        self.assertGreater(max(b.get("direct_field", 0) for b in result["bursts"]), 0.9)

    @patch.object(phy, "DIRECT_MODE", True)
    def test_sync_bursts_are_recognised_up_to_1_khz_off(self):
        for offset in (-1000, 0, 1000):
            found = [b for seed in range(12) for b in matched(run("dsb", 14, seed, offset=offset))]
            self.assertGreaterEqual(len(found), 11, offset)
            for b in found:
                self.assertEqual((b["training"], b["rule"]), ("direct_sync", "direct"))
                self.assertLess(abs(b["residual_offset_hz"] - offset), 300)

    @patch.object(phy, "DIRECT_MODE", True)
    def test_other_bursts_are_not(self):
        for kind in ("nub", "cub", "dsb"):
            for seed in range(12):
                for b in matched(run(kind, 14, seed, training=False)):
                    self.assertNotEqual(b["rule"], "direct", (kind, seed))
        for seed in range(12):
            self.assertEqual({b["rule"] for b in matched(run("nub", 20, seed))}, {"standard"})

    @patch.object(phy, "DIRECT_MODE", True)
    def test_the_word_alone_is_not_enough(self):
        with patch.object(phy, "DIRECT_FIELD_BITS", "01" * 40):         # what the generator sends; phy still wants its own
            self.assertFalse(any(run("dsb", 20, seed)["accepted"] for seed in range(12)))

    @patch.object(phy, "DIRECT_MODE", True)
    def test_never_teaches_the_receivers_frequency(self):
        burst = matched(run("dsb", 25, 1))[0]
        hit = {"confirmed": True, "tetra_channel": 104, "peak_snr_db": 25.0, "strength_reliable": True,
               "frequency_hz": 382.6125e6, "matched_burst": burst}
        self.assertEqual(autocal.burst_offset(hit), (None, "not the standard rule"))
        self.assertIsNotNone(autocal.burst_offset({**hit, "matched_burst": {**burst, "rule": "standard"}})[0])


if __name__ == "__main__":
    unittest.main()
