import re
from typing import Dict, List, Optional
from pydantic import BaseModel, Field
from ollama import chat, ResponseError
from auraloop_core import CAUSES, TESTS


class IntakeWeights(BaseModel):
    acute_mental_stress: float = Field(ge=0.0, le=1.0)
    mental_fatigue: float = Field(ge=0.0, le=1.0)
    physical_under_recovery: float = Field(ge=0.0, le=1.0)
    low_alertness_inactivity: float = Field(ge=0.0, le=1.0)


SYSTEM_PROMPT = """
You are AuraLoop, a perceptive, grounded wellness coach running short biometric
experiments to figure out what is behind the user's elevated heart rate or fatigue.

Candidate causes & their matching sessions:
- acute_mental_stress -> slow_breathing (measured after returning to normal breathing)
- mental_fatigue -> quiet_eyes_closed_rest
- physical_under_recovery -> lying_down_then_standing
- low_alertness_inactivity -> light_movement

Core Rules:
1. Math belongs to Python: never invent or alter probabilities or sensor numbers.
2. Sound like a sharp human peer, NOT a status report. Vary your phrasing across turns.
3. Never start with filler like "Thank you for completing...", "Let's take a look at...",
   or "Here is a response:". Never wrap your reply in quotes.
4. Highlight the most meaningful shifts (the top 1-2 causes and the HR/RMSSD change)
   in natural sentences rather than dumping the same 4-bullet list every turn.
5. Keep a natural reminder that this is a wellness estimate, not a medical diagnosis—vary
   how you phrase it so it doesn't sound copy-pasted.
6. End mid-loop replies with a brief, engaging prompt or question (e.g., checking how
   the session felt or asking if they are ready for the next test).
"""


def _clean_reply(text: str) -> str:
    cleaned = text.strip()
    cleaned = re.sub(r"^(Here['’]s|Here is)[^:\n]*:\s*", "", cleaned, flags=re.IGNORECASE)
    if len(cleaned) >= 2 and cleaned[0] == '"' and cleaned[-1] == '"':
        cleaned = cleaned[1:-1].strip()
    return cleaned


def _describe_biometric_shift(last_log: Optional[Dict]) -> str:
    if not last_log:
        return "Stage: Initial intake (no test run yet)."

    d_hr = last_log["delta_hr"]
    d_rm = last_log["delta_log_rmssd"]
    test = last_log["test"]

    hr_note = (
        f"heart rate dropped by {abs(d_hr):.1f} bpm"
        if d_hr < -1.0
        else f"heart rate rose by {d_hr:.1f} bpm"
        if d_hr > 1.0
        else f"heart rate barely budged ({d_hr:+.1f} bpm)"
    )
    rm_note = (
        f"RMSSD rebounded ({d_rm:+.3f} log-ms)"
        if d_rm > 0.08
        else f"RMSSD dipped ({d_rm:+.3f} log-ms)"
        if d_rm < -0.05
        else f"RMSSD stayed flat ({d_rm:+.3f} log-ms)"
    )
    return (
        f"Stage: Loop {last_log['loop']} just finished '{test}'. "
        f"Physiological response: {hr_note} and {rm_note}."
    )


class OllamaCoach:
    def __init__(self, model: str = "llama3.2"):
        self.model = model

    def extract_intake_priors(self, user_message: str) -> Dict[str, float]:
        prompt = f"""
User check-in: "{user_message}"

Assign starting weights (0.0 to 1.0) across the four wellness causes based on the user's
description. Return valid JSON matching the schema.
"""
        try:
            resp = chat(
                model=self.model,
                messages=[
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": prompt},
                ],
                format=IntakeWeights.model_json_schema(),
                options={"temperature": 0.0},
            )
            parsed = IntakeWeights.model_validate_json(resp.message.content)
            return {c: getattr(parsed, c) for c in CAUSES}
        except (ResponseError, Exception):
            return {c: 0.25 for c in CAUSES}

    def generate_reply(
        self,
        history: List[Dict[str, str]],
        user_message: str,
        probs: Dict[str, float],
        status_info: Dict,
        last_log: Optional[Dict] = None,
    ) -> str:
        ranked = sorted(probs.items(), key=lambda x: x[1], reverse=True)
        ranked_str = ", ".join(f"{k} ({v*100:.1f}%)" for k, v in ranked)
        shift_context = _describe_biometric_shift(last_log)
        already_finished = status_info["status"] in ("converged", "inconclusive")

        if already_finished:
            goal = (
                f"Session status is ALREADY '{status_info['status'].upper()}' with leading estimate "
                f"'{status_info['cause']}' at {status_info['confidence']*100:.1f}%. "
                f"Do NOT repeat the full multi-paragraph recap from earlier turns. "
                f"Reply in 2-3 short, natural sentences addressing '{user_message}', mention "
                f"that no new biometric loop ran from chat alone, remind them this is a wellness "
                f"estimate (not a medical diagnosis), and mention 'Reset Loop' if they want a new run."
            )
        else:
            t_key = status_info["next_test"]
            goal = (
                f"CONTINUE LOOP. Next selected experiment: '{t_key}' ({TESTS[t_key]}). "
                f"Explain briefly what this test will tell us between the top contenders "
                f"({ranked[0][0]} vs {ranked[1][0]}) and check if they're ready or have questions."
            )

        messages = [{"role": "system", "content": SYSTEM_PROMPT}]
        for msg in history[-8:]:
            messages.append({"role": "role" if False else msg["role"], "content": msg["content"]})

        coaching_brief = (
            f"[Internal Python State — do not expose raw brackets]\n"
            f"User input: {user_message}\n"
            f"Ranked probabilities: {ranked_str}\n"
            f"{shift_context}\n"
            f"Goal for this turn: {goal}"
        )
        messages.append({"role": "user", "content": coaching_brief})

        try:
            resp = chat(
                model=self.model,
                messages=messages,
                options={"temperature": 0.55, "repeat_penalty": 1.15},
            )
            return _clean_reply(resp.message.content)
        except (ResponseError, Exception):
            top_c, top_p = ranked[0]
            return (
                f"This run is already {status_info['status']} around {top_c} ({top_p*100:.1f}%). "
                f"Click 'Reset Loop' in the sidebar to start a fresh experiment (wellness estimate only, not a medical diagnosis)."
            )

    @staticmethod
    def _matching_test(cause: str) -> str:
        mapping = {
            "acute_mental_stress": "slow_breathing",
            "mental_fatigue": "quiet_eyes_closed_rest",
            "physical_under_recovery": "lying_down_then_standing",
            "low_alertness_inactivity": "light_movement",
        }
        return mapping.get(cause, "quiet_eyes_closed_rest")