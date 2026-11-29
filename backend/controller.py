"""Session controller: runs the loop. Timers advance whenever status is read."""
import threading

from fastapi import APIRouter, HTTPException, Query

from backend import clock, compare, detector, history, personal, resting, selector
from backend.recording import DURATIONS, POST_SETTLE_S, Recording
from backend.sessions import SESSIONS

BASELINE_SETTLE_S = 15  # same seated wait before every baseline
CALIBRATE_SETTLE_S = 60
ACCEPT_LIMIT_S = 120    # after this, the baseline is too old
MAX_TESTS = 2           # per sitting, while looking for something that helps
MAX_FAILURES = 3        # failed recordings in a row before stopping
USER_PATTERN = r"^[A-Za-z0-9_-]{1,40}$"
BUSY = ("idle", "result", "stopped")  # phases where nothing is running


def make_controller(recordings, beliefs_state, apply_update):
    router = APIRouter(prefix="/session")
    lock = threading.Lock()
    fast = clock.SPEED > 1  # demo mode: every duration runs 10x faster
    c = {}

    def reset():
        c.update(run=beliefs_state["run"], phase="idle", since=clock.now(),
                 wait=None, suggestion=None, declined=[], failures=0, message="",
                 outcome=None, mode="reduce", hr_check=None, calibrating=None,
                 trend=None, rest_match=None, last_trial=None)
        recordings.clear()

    reset()

    def go(phase, wait=None, message=""):
        c.update(phase=phase, since=clock.now(), wait=wait, message=message)

    def clear():
        recordings.clear()

    def stop(message):
        clear()
        c["suggestion"] = None
        go("stopped", message=message)

    def new_baseline(message="", settle=None):
        clear()
        c["suggestion"] = None
        go("baseline_settle", BASELINE_SETTLE_S if settle is None else settle,
           message or "Sit still and breathe normally.")

    def record(name):
        skip = POST_SETTLE_S if name == "post" else 0
        recordings[name] = Recording(DURATIONS[name], skip_s=skip)
        recordings[name].start()
        go(name, message="Sit still and relax. We measure while you settle."
           if skip else "Recording. Sit still and breathe normally.")

    def eligible():
        # Hydration is offered only after a clear "no" to a fluid limit.
        return [name for name in SESSIONS
                if name != "hydration" or beliefs_state["fluid_restricted"] is False]

    def tried():
        return [h["session"] for h in beliefs_state["history"]]

    def finish(helped, session, message):
        clear()
        c["suggestion"] = None
        c["outcome"] = {"helped": helped, "session": session}
        go("result", message=message)

    def suggest():
        available = [name for name in eligible()
                     if name not in c["declined"] and name not in tried()]
        if not available:
            finish(False, None, "No suggested experiment lowered HR enough this time.")
            return False
        if c["mode"] == "find_cause":
            # Narrowing down the cause: pick the most informative experiment.
            declined_or_done = [n for n in SESSIONS if n not in available]
            name = selector.rank(beliefs_state["probabilities"],
                                 beliefs_state["history"], declined_or_done)[0]["session"]
            stats, mode = {}, "find_cause"
        else:
            stats = personal.counts(beliefs_state["user_id"],
                                    beliefs_state["situation"])
            name, mode = personal.choose(stats, available,
                                         situation=beliefs_state["situation"])
        c["suggestion"] = {"session": name, **SESSIONS[name], "selection_mode": mode,
                           "why": personal.explain(stats, name, mode,
                                                   beliefs_state["situation"])}
        return True

    def score_rest():
        """A quiet-rest trial only feeds the comparison, never the scores."""
        session = c["rest_match"]
        before = recordings["baseline"].report()["mean_hr"]
        after = recordings["post"].report()["final_hr"]
        drop = round(before - after, 1)
        compare.record(beliefs_state["user_id"], beliefs_state["situation"],
                       session, "rest", drop, before)
        c["last_trial"] = {"kind": "rest", "matched_to": session, "drop_bpm": drop}
        finish(None, None, "Quiet-rest comparison saved.")

    def score():
        """Run the updates after a usable post recording."""
        session = c["suggestion"]["session"]
        series = history.series(recordings.get("baseline"), c.get("activity_done"),
                                recordings.get("post"))  # apply_update clears them
        entry = apply_update(session)["history"][-1]
        entry["activity_slope_bpm_per_min"] = c["trend"]
        helped = entry["outcome"] == "drop"
        compare.record(beliefs_state["user_id"], beliefs_state["situation"],
                       session, "experiment", round(-entry["change_bpm"], 1),
                       entry["before_hr"])
        c["last_trial"] = {"kind": "experiment", **entry}
        personal.record(beliefs_state["user_id"], beliefs_state["situation"],
                        session, helped)
        history.add(beliefs_state["user_id"], beliefs_state["situation"], entry, series)
        left = [n for n in eligible()
                if n not in tried() and n not in c["declined"]]
        if c["mode"] == "find_cause":
            decision = beliefs_state["decision"]["status"]
            if decision != "continue":
                finish(helped, session, f"Cause testing finished: {decision}.")
            elif not left:
                finish(helped, session, "No experiments left. The cause is still unclear.")
            else:
                new_baseline("Probabilities updated. Sit still for the next test.")
        elif helped:
            finish(True, session, "A sustained HR drop was detected after this experiment.")
        elif not left:
            finish(False, None, "No experiment was followed by a sustained drop.")
        elif len(tried()) >= MAX_TESTS:
            finish(False, None, "No clear HR drop yet. We can try other options another "
                                "time. If symptoms are concerning, don't wait.")
        else:
            clear()
            c["suggestion"] = None
            go("offer_more", message="No clear HR drop yet. Try another, or stop for now?")

    def check_baseline():
        """Suggest an experiment only if HR is elevated for this user."""
        hr = recordings["baseline"].report()["mean_hr"]
        user = beliefs_state["user_id"]
        verdict = resting.check(user, hr)
        c["hr_check"] = {"current_hr": hr, "usual_hr": resting.usual(user),
                         "verdict": verdict}
        if verdict == "very_high":
            stop("Your heart rate reading is very high for sitting still. Don't start "
                 "an experiment. If you feel unwell, or have chest pain, fainting or "
                 "trouble breathing, get emergency help now. Otherwise check the band "
                 "and speak to a doctor if it stays high.")
        elif c["rest_match"]:
            if verdict != "elevated":
                finish(None, None, "HR is not elevated, so this rest comparison "
                                   "was not run.")
            else:
                start_activity(SESSIONS[c["rest_match"]]["activity_s"],
                               "Quiet-rest comparison: sit quietly and breathe normally.")
        elif verdict == "usual":
            finish(None, None, "HR is not elevated compared with your usual resting "
                               "HR, so no experiment is suggested now.")
        elif suggest():
            go("prescribe", message="HR is elevated. Accept or decline the experiment.")

    def start_activity(seconds, message):
        go("activity", seconds, message)
        # Movement is expected in some activities, so it isn't rejected here.
        recordings["activity"] = Recording(seconds, reject_moving=False)
        recordings["activity"].start()

    def end_calibration(status):
        user = c["calibrating"]
        c["calibrating"] = None
        spread = (detector.variability(recordings["calibrate"])
                  if status["status"] == "complete" else None)
        clear()
        if status["status"] != "complete":
            go("idle", message="Not enough heart rate data. Please calibrate again.")
        elif status["mean_hr"] >= 100:
            go("idle", message="HR was 100 bpm or more, so it was not saved as resting HR. "
                               "Try later when calm; if it stays high, speak to a doctor.")
        else:
            resting.add(user, status["mean_hr"])
            if spread is not None:
                resting.add_spread(user, spread)
            go("idle", message=f"Saved resting HR reading: {status['mean_hr']} bpm. "
                               f"Required drop: {detector.threshold(resting.spread(user))} bpm.")

    def can_continue():
        return (c["phase"] == "result" and not c["rest_match"] and bool(beliefs_state["history"])
                and beliefs_state["decision"]["status"] == "continue"
                and any(n not in tried() and n not in c["declined"] for n in eligible()))

    def failed():
        c["failures"] += 1
        c["last_trial"] = {"kind": "uncertain", "reason": "poor or missing data"}
        if c["failures"] >= MAX_FAILURES:
            stop("Heart rate data was insufficient too many times. Check the band.")
        else:
            new_baseline("Uncertain: poor or missing data. Not scored. We'll measure again.")

    def tick():
        if c["run"] != beliefs_state["run"]:
            reset()  # a new intake started
        phase = c["phase"]
        waited = clock.now() - c["since"]
        timed_out = c["wait"] is not None and waited >= c["wait"]
        if phase == "calibrate_settle" and timed_out:
            record("calibrate")
        elif phase == "calibrate":
            status = recordings["calibrate"].report()
            if status["status"] != "recording":
                end_calibration(status)
        elif phase == "baseline_settle" and timed_out:
            record("baseline")
        elif phase == "baseline":
            status = recordings["baseline"].report()["status"]
            if status == "complete":
                check_baseline()
            elif status == "failed":
                failed()
        elif phase == "activity" and timed_out:
            c["activity_done"] = recordings.pop("activity")
            c["trend"] = detector.slope_per_min(c["activity_done"])
            name = c["rest_match"] or c["suggestion"]["session"]
            # The first part of "post" is settling time, so only wait for
            # whatever this activity needs beyond that.
            extra = SESSIONS[name]["settle_s"] - POST_SETTLE_S
            if extra > 0:
                go("settle", extra,
                   "Activity finished. Sit still and breathe normally.")
            else:
                record("post")
        elif phase == "settle" and timed_out:
            record("post")
        elif phase == "post":
            status = recordings["post"].report()["status"]
            if status == "complete":
                c["failures"] = 0
                if c["rest_match"]:
                    score_rest()
                else:
                    score()
            elif status == "failed":
                failed()

    def learned():
        if beliefs_state["user_id"] is None:
            return None
        return personal.summary(beliefs_state["user_id"],
                                beliefs_state["situation"], eligible())

    def comparisons():
        if beliefs_state["user_id"] is None:
            return []
        rows = [compare.assess(beliefs_state["user_id"], beliefs_state["situation"], n)
                for n in eligible()]
        return [r for r in rows if r["experiment_trials"] or r["rest_trials"]]

    def snapshot():
        left = None
        if c["wait"] is not None:
            left = max(0, round(c["wait"] - (clock.now() - c["since"])))
        elif c["phase"] in ("baseline", "post", "calibrate"):
            left = recordings[c["phase"]].report().get("seconds_left")
        return {"phase": c["phase"], "seconds_left": left, "message": c["message"],
                "suggestion": c["suggestion"], "declined": c["declined"],
                "fast_demo": fast, "probabilities": beliefs_state["probabilities"],
                "decision": beliefs_state["decision"],
                "history": beliefs_state["history"],
                "mode": c["mode"], "hr_check": c["hr_check"],
                "can_continue": can_continue(),
                "outcome": c["outcome"], "personalization": learned(),
                "last_trial": c["last_trial"], "rest_match": c["rest_match"],
                "rest_comparisons": comparisons()}

    @router.get("")
    def status():
        with lock:
            tick()
            return snapshot()

    @router.post("/start")
    def start(settle_s: float = Query(None, ge=0, le=60)):
        """settle_s: quiet time still needed, e.g. after a spoken check-in."""
        with lock:
            tick()
            if beliefs_state["probabilities"] is None or c["phase"] != "idle":
                raise HTTPException(409, "send a new intake before starting")
            if beliefs_state["history"]:
                raise HTTPException(409, "send a new intake before starting")
            if resting.usual(beliefs_state["user_id"]) is None:
                raise HTTPException(409, "set or calibrate your usual resting HR first")
            new_baseline(settle=settle_s)
            return snapshot()

    @router.post("/compare-rest")
    def compare_rest(match: str):
        """Run quiet rest with the same timing as one experiment. Send intake first."""
        with lock:
            tick()
            if match not in SESSIONS:
                raise HTTPException(422, "unknown experiment")
            if (beliefs_state["probabilities"] is None or c["phase"] != "idle"
                    or beliefs_state["history"]):
                raise HTTPException(409, "send a new intake before starting")
            if resting.usual(beliefs_state["user_id"]) is None:
                raise HTTPException(409, "set or calibrate your usual resting HR first")
            c["rest_match"] = match
            new_baseline()
            return snapshot()

    @router.post("/resting")
    def set_resting(user_id: str = Query(pattern=USER_PATTERN),
                    hr: float = Query(ge=35, lt=100)):
        """For users who already know their usual resting HR."""
        with lock:
            resting.add(user_id, hr)
            return {"user_id": user_id, "usual_hr": resting.usual(user_id)}

    @router.post("/calibrate")
    def calibrate(user_id: str = Query(pattern=USER_PATTERN)):
        """Measure resting HR. Use only when calm, well and rested."""
        with lock:
            tick()
            if c["phase"] not in BUSY:
                raise HTTPException(409, "a session is already running")
            clear()
            c.update(calibrating=user_id, suggestion=None)
            go("calibrate_settle", CALIBRATE_SETTLE_S,
               "Calibration: do this only when calm and rested. Sit still.")
            return snapshot()

    @router.post("/continue")
    def keep_testing():
        """After a result, keep testing to narrow down the cause."""
        with lock:
            tick()
            if not can_continue():
                raise HTTPException(409, "there is nothing to continue")
            c.update(mode="find_cause", outcome=None, failures=0)
            new_baseline("Testing the cause. Sit still and breathe normally.")
            return snapshot()

    @router.post("/another")
    def another():
        """The user chooses to try one more activity."""
        with lock:
            tick()
            if c["phase"] != "offer_more":
                raise HTTPException(409, "another test isn't being offered now")
            new_baseline()
            return snapshot()

    @router.post("/accept")
    def accept():
        with lock:
            tick()
            if c["phase"] != "prescribe":
                raise HTTPException(409, "there is no suggestion to accept")
            if clock.now() - c["since"] > ACCEPT_LIMIT_S:
                new_baseline("The baseline is too old. Let's measure it again.")
            else:
                start_activity(c["suggestion"]["activity_s"],
                               c["suggestion"]["instructions"])
            return snapshot()

    @router.post("/decline")
    def decline():
        with lock:
            tick()
            if c["phase"] != "prescribe":
                raise HTTPException(409, "there is no suggestion to decline")
            c["declined"].append(c["suggestion"]["session"])
            since = c["since"]
            if suggest():
                c["since"] = since  # declining doesn't make the baseline newer
            return snapshot()

    @router.post("/stop")
    def stop_now():
        with lock:
            tick()
            stop("Stopped by the user.")
            return snapshot()

    return router
