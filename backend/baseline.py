import time
from statistics import mean, median

DURATION = 60       # seconds
MIN_READINGS = 42   # temporary: 70% of one reading per second
MIN_QUALITY = 0.5   # temporary cut-off


class Baseline:
    def __init__(self):
        self.started = None
        self.readings = []

    def start(self):
        self.started = time.monotonic()
        self.readings = []

    def elapsed(self):
        return time.monotonic() - self.started

    def add(self, sample):
        if self.started is None or self.elapsed() >= DURATION:
            return
        if sample.quality is not None and sample.quality < MIN_QUALITY:
            return
        self.readings.append(sample)

    def report(self):
        if self.started is None:
            return {"status": "not_started"}
        if self.elapsed() < DURATION:
            return {
                "status": "recording",
                "seconds_left": int(DURATION - self.elapsed()) + 1,
                "good_readings": len(self.readings),
            }
        hr = [s.hr for s in self.readings if s.hr is not None]
        rmssd = [s.rmssd for s in self.readings if s.rmssd is not None]
        if len(hr) < MIN_READINGS:
            return {"status": "failed", "reason": "not enough good heart rate readings",
                    "good_readings": len(hr)}
        return {
            "status": "complete",
            "good_readings": len(self.readings),
            "mean_hr": round(mean(hr), 1),
            "median_rmssd": round(median(rmssd), 1) if len(rmssd) >= MIN_READINGS else None,
        }
