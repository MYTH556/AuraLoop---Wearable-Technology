"""Data checks for spaced heart rate readings.

In a bench test with auto-restart, this band gave about one reading every 30 s
(25 to 44 s). This is not continuous heart rate. The SDK gives no signal
quality, so these checks cannot catch every bad reading.
"""
from math import ceil
from statistics import median

from backend import clock

MAX_GAP_S = 75        # allows one missed reading
SECONDS_PER_READING = 45  # sets the fewest readings a recording needs
FINAL_COUNT = 3       # "final HR" is the median of this many last readings
DUPLICATE_S = 2       # the band reports each reading twice
MOVING = {1, 2}       # SDK activity states: walking, running
HR_RANGE = (35, 200)
DURATIONS = {"baseline": 105, "post": 180, "calibrate": 300, "activity": 180}
POST_SETTLE_S = 60    # start of "post": saved for the graph, not scored


class Recording:
    def __init__(self, duration=180, reject_moving=True, skip_s=0):
        self.duration = duration
        self.skip_s = skip_s
        self.reject_moving = reject_moving
        self.started = None
        self.readings = []
        self.last_seen = None
        self.rejected = {"moving": 0, "out_of_range": 0, "duplicate": 0}

    def start(self):
        self.started = clock.now()

    def add(self, sample):
        if self.started is None:
            return
        t = clock.now() - self.started
        if t >= self.duration:
            return
        if (self.last_seen is not None and sample.hr == self.last_seen[1]
                and t - self.last_seen[0] < DUPLICATE_S):
            self.rejected["duplicate"] += 1
            return
        self.last_seen = (t, sample.hr)
        if self.reject_moving and sample.state in MOVING:
            self.rejected["moving"] += 1
            return
        if not HR_RANGE[0] <= sample.hr <= HR_RANGE[1]:
            self.rejected["out_of_range"] += 1
            return
        self.readings.append((t, sample.hr))

    def scored(self):
        """The readings that count: those after the settling part."""
        return [(t, hr) for t, hr in self.readings if t >= self.skip_s]

    def needed(self):
        return max(3, ceil((self.duration - self.skip_s) / SECONDS_PER_READING))

    def report(self):
        if self.started is None:
            return {"status": "not_started"}
        elapsed = clock.now() - self.started
        if elapsed < self.duration:
            return {"status": "recording",
                    "seconds_left": int(self.duration - elapsed) + 1,
                    "readings": len(self.readings)}
        scored = self.scored()
        times = [self.skip_s] + [t for t, _ in scored] + [self.duration]
        longest_gap = max(b - a for a, b in zip(times, times[1:]))
        info = {"readings": len(scored), "rejected": dict(self.rejected),
                "longest_gap_s": round(longest_gap, 1)}
        if len(scored) < self.needed() or longest_gap > MAX_GAP_S:
            return {"status": "failed", "reason": "missing or rejected heart rate data",
                    **info}
        values = [hr for _, hr in scored]
        return {"status": "complete", **info,
                "mean_hr": round(float(median(values)), 1),
                "final_hr": round(float(median(values[-FINAL_COUNT:])), 1)}
