from typing import Optional

from fastapi import FastAPI, HTTPException
from fastapi import Path as UrlPath
from pydantic import BaseModel, ConfigDict, Field

from backend import detector, history, resting
from backend.belief_api import make_router
from backend.chat import make_chat_router
from backend.controller import make_controller

app = FastAPI(title="AuraLoop")


class Sample(BaseModel):
    model_config = ConfigDict(extra="forbid")

    timestamp: float
    hr: int = Field(gt=0, le=255)
    state: Optional[int] = Field(None, ge=0, le=5)


samples = []
recordings = {}  # filled by the session controller


@app.get("/")
def home():
    return {"message": "AuraLoop backend is running"}


@app.post("/samples")
def receive(sample: Sample):
    samples.append(sample)
    del samples[:-3600]
    for recording in list(recordings.values()):
        recording.add(sample)
    return {"status": "received", "stored": len(samples)}


@app.get("/samples/latest")
def latest():
    if not samples:
        raise HTTPException(404, "no samples yet")
    return samples[-1]


@app.get("/profile/{user_id}")
def profile(user_id: str = UrlPath(pattern=r"^[A-Za-z0-9_-]{1,40}$")):
    return history.profile(user_id)


@app.get("/comparison")
def comparison():
    """The detector's result for the latest baseline and post recordings."""
    before = recordings.get("baseline")
    after = recordings.get("post")
    if not before or not after or any(
            r.report()["status"] != "complete" for r in (before, after)):
        raise HTTPException(409, "no usable baseline and post recordings")
    base = before.report()["mean_hr"]
    final = after.report()["final_hr"]
    user = belief_state["user_id"]
    spread = resting.spread(user)
    needed = detector.threshold(spread)
    return {"before_hr": base, "after_hr": final,
            "change_bpm": round(final - base, 1),
            "outcome": detector.detect(base, after, needed),
            "needed_drop_bpm": needed,
            "threshold_source": "default" if spread is None else "personal"}


app.include_router(make_chat_router())
belief_router = make_router(recordings, comparison)
handlers = {route.name: route.endpoint for route in belief_router.routes}
app.include_router(belief_router)
belief_state = handlers["read"]()  # the shared belief state
app.include_router(make_controller(
    recordings,
    belief_state,
    handlers["apply"]))
