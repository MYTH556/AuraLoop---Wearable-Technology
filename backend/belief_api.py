import json
import time
from pathlib import Path
from typing import Literal, Optional

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from backend import beliefs, personal, selector
from backend.sessions import SESSIONS

LOG = Path("logs") / "loops.jsonl"


class Intake(BaseModel):
    model_config = ConfigDict(extra="forbid")

    stress_level: Optional[int] = Field(None, ge=0, le=10)
    mind_tired_level: Optional[int] = Field(None, ge=0, le=10)
    muscle_tension_level: Optional[int] = Field(None, ge=0, le=10)
    thirst_level: Optional[int] = Field(None, ge=0, le=10)
    environment_discomfort_level: Optional[int] = Field(None, ge=0, le=10)
    hours_since_drink: Optional[float] = Field(None, ge=0, le=48)
    fluid_restricted: Optional[bool] = None
    user_id: str = Field("default", pattern=r"^[A-Za-z0-9_-]{1,40}$")


def write_log(entry):
    LOG.parent.mkdir(exist_ok=True)
    with LOG.open("a") as f:
        f.write(json.dumps({"time": time.time(), **entry}) + "\n")


def make_router(recordings, comparison):
    router = APIRouter()
    state = {"run": None, "probabilities": None, "history": [], "decision": None,
             "fluid_restricted": None, "user_id": None, "situation": None}

    def clear_recordings():
        recordings.clear()

    @router.post("/intake")
    def start_run(intake: Intake):
        answers = intake.model_dump()
        state.update(run=time.time(), probabilities=beliefs.prior_from_intake(answers),
                     history=[], decision={"status": "continue", "top_cause": None},
                     fluid_restricted=intake.fluid_restricted, user_id=intake.user_id,
                     situation=personal.situation_from(answers))
        clear_recordings()
        write_log({"run": state["run"], "event": "intake", "answers": answers,
                   "probabilities": state["probabilities"]})
        return state

    @router.get("/next-session")
    def next_session(declined: Optional[str] = None):
        if state["probabilities"] is None:
            raise HTTPException(409, "send intake first")
        if state["decision"]["status"] != "continue":
            raise HTTPException(409, "this run has finished; send intake to start again")
        skip = declined.split(",") if declined else []
        if state["fluid_restricted"] is not False:
            skip.append("hydration")  # offered only after a clear "no"
        ranking = selector.rank(state["probabilities"], state["history"], skip)
        if not ranking:
            raise HTTPException(409, "no sessions left to suggest")
        best = ranking[0]["session"]
        return {"suggested": best, "details": SESSIONS[best], "ranking": ranking}

    @router.get("/beliefs")
    def read():
        return state

    @router.post("/beliefs/update/{session}")
    def apply(session: Literal["paced_breathing", "music", "pmr", "hydration",
                               "change_environment"]):
        if state["probabilities"] is None:
            raise HTTPException(409, "send intake first")
        result = comparison()  # raises 409 unless both recordings are complete
        if session == "hydration" and state["fluid_restricted"] is not False:
            raise HTTPException(409, "hydration is not available for this user")
        used = sum(h["session"] == session for h in state["history"])
        prior = state["probabilities"]
        outcome, posterior = beliefs.update(prior, session, result["change_bpm"], used,
                                          result["outcome"])
        entry = {"loop": len(state["history"]) + 1, "session": session, **result,
                 "outcome": outcome, "prior": prior, "posterior": posterior}
        state["history"].append(entry)
        state["probabilities"] = posterior
        state["decision"] = beliefs.decide(posterior, len(state["history"]))
        clear_recordings()  # the same readings can't be counted twice
        write_log({"run": state["run"], "event": "loop", **entry,
                   "decision": state["decision"]})
        return state

    return router
