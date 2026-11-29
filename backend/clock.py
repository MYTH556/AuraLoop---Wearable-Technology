"""One clock for the whole app. Demo mode runs it 10 times faster."""
import os
import time

SPEED = 10 if os.environ.get("AURA_FAST") == "1" else 1


def now():
    return time.monotonic() * SPEED
