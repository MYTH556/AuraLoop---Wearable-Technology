"""Response detector for spaced readings.

Medians reduce the effect of single odd readings. All limits are prototype
assumptions that need testing with more real data.
"""
from statistics import linear_regression, median, stdev

from backend.recording import FINAL_COUNT

MIN_THRESHOLD_BPM = 5.0
# 2 x sqrt(2/6): about two standard errors between two sets of six readings,
# if readings were independent. A rough guide, not a validated test.
NOISE_FACTOR = 1.15
MIN_CALIBRATION_READINGS = 7


def variability(calibration):
    """Spread of the single readings in a quiet recording."""
    values = [hr for _, hr in calibration.readings]
    if len(values) < MIN_CALIBRATION_READINGS:
        return None
    return round(stdev(values), 2)


def threshold(user_variability):
    if user_variability is None:
        return MIN_THRESHOLD_BPM
    return round(max(MIN_THRESHOLD_BPM, NOISE_FACTOR * user_variability), 1)


def detect(baseline_hr, post, needed_bpm):
    """post is a complete Recording. Returns 'drop', 'rise' or 'little_change'.

    The change must show in the whole recording AND in its last few readings.
    """
    values = [hr for _, hr in post.scored()]
    overall = median(values)
    final = median(values[-FINAL_COUNT:])
    if max(overall, final) <= baseline_hr - needed_bpm:
        return "drop"
    if min(overall, final) >= baseline_hr + needed_bpm:
        return "rise"
    return "little_change"


def slope_per_min(activity):
    """HR trend during the activity. Supporting information only."""
    if len(activity.readings) < 4:
        return None
    xs, ys = zip(*activity.readings)
    return round(linear_regression(xs, ys).slope * 60, 2)
