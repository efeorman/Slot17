"""One analysis window as the receiver's own int16 samples, turned into complex64 only where it is looked at (1.14.0).

Until 1.13.4 every window of 1.88 million samples was first turned into complex64 as a whole, through three temporary
arrays of 15 MB, and copied once more by the channel grid. The grid needs the samples a few thousand at a time
(slowmode.channelise), and everything after it only the few milliseconds around a candidate. Both now take them from
here. The same numbers bit for bit (tests/test_light_path.py), for about a third less processor time in a quiet band.
"""
import numpy as np


class Int16Window:
    """`raw` is int16 I, Q, I, Q... and stays as it is. len(), slices and numpy.asarray() work as on a complex64 array."""

    def __init__(self, raw):
        self.raw = raw
        self._pairs = raw.reshape(-1, 2)

    def __len__(self):
        return len(self._pairs)

    def __getitem__(self, part):
        if not isinstance(part, slice):
            raise TypeError("a window of samples is read in slices")
        # A step picks I/Q pairs first, so a sparse look (the input health check) converts only what it takes.
        return self._pairs[part].astype(np.float32, order="C").view(np.complex64)[:, 0]

    def __array__(self, dtype=None, copy=None):
        if copy is False:
            raise ValueError("complex samples can't be had from int16 without a copy")
        whole = self[:]
        return whole if dtype is None else whole.astype(dtype, copy=False)

    def into(self, out, start):
        """Samples from `start` on into `out`, a C-contiguous complex64 array of any shape, without a copy between."""
        flat = out.view(np.float32).reshape(-1)
        np.copyto(flat, self.raw[2 * start:2 * start + len(flat)])
