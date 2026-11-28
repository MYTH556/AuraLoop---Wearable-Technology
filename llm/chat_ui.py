import streamlit as st
from auraloop_core import (
    CAUSES,
    TESTS,
    WristbandSimulator,
    AuraLoopEngine,
    extract_clean_features,
)
from llm_module import OllamaCoach

st.set_page_config(page_title="AuraLoop Live Chat", layout="wide")
st.title("AuraLoop — Closed-Loop Biometric Chat")
st.caption("Wellness estimation only — not a medical diagnosis.")

if "engine" not in st.session_state:
    st.session_state.engine = AuraLoopEngine()
if "sim" not in st.session_state:
    st.session_state.sim = WristbandSimulator(true_cause="acute_mental_stress")
if "messages" not in st.session_state:
    st.session_state.messages = [
        {
            "role": "assistant",
            "content": "Hi! Tell me how you're feeling right now—stressed, mentally drained, physically sore, or sluggish?",
        }
    ]
if "intake_done" not in st.session_state:
    st.session_state.intake_done = False
if "baseline" not in st.session_state:
    st.session_state.baseline = None
if "skipped_tests" not in st.session_state:
    st.session_state.skipped_tests = []

with st.sidebar:
    st.header("Ollama & Simulator Settings")
    model_name = st.text_input("Ollama Model", value="llama3.2")
    sim_cause = st.selectbox("Simulated True Cause", CAUSES)

    if st.button("Reset Loop"):
        st.session_state.engine = AuraLoopEngine()
        st.session_state.sim = WristbandSimulator(true_cause=sim_cause)
        st.session_state.messages = [
            {
                "role": "assistant",
                "content": "Loop reset! Describe how you feel right now to set our starting baseline.",
            }
        ]
        st.session_state.intake_done = False
        st.session_state.baseline = None
        st.session_state.skipped_tests = []
        st.rerun()

    st.session_state.sim.true_cause = sim_cause
    st.divider()
    st.subheader("Live Cause Probabilities")
    for cause, prob in st.session_state.engine.probs.items():
        st.progress(min(1.0, max(0.0, float(prob))), text=f"{cause}: {prob*100:.1f}%")

coach = OllamaCoach(model=model_name)
engine: AuraLoopEngine = st.session_state.engine
sim: WristbandSimulator = st.session_state.sim

chat_col, exp_col = st.columns([1.35, 1.0])

with chat_col:
    for msg in st.session_state.messages:
        with st.chat_message(msg["role"]):
            st.write(msg["content"])

    user_input = st.chat_input("Type your check-in, question, or pushback...")


    
    if user_input:
        if user_input.strip().lower() in {"reset loop", "reset"}:
            st.session_state.engine = AuraLoopEngine()
            st.session_state.sim = WristbandSimulator(true_cause=sim_cause)
            st.session_state.baseline = None
            st.session_state.skipped_tests = []
            st.session_state.intake_done = False
            st.session_state.messages = [
                {
                    "role": "assistant",
                    "content": "Loop reset! Tell me how you're feeling right now to set a fresh baseline.",
                }
            ]
            st.rerun()
        st.session_state.messages.append({"role": "user", "content": user_input})
        with st.chat_message("user"):
            st.write(user_input)

        if not st.session_state.intake_done:
            with st.spinner("Analyzing intake & taking baseline reading..."):
                weights = coach.extract_intake_priors(user_input)
                engine.set_intake_priors(weights)
                hr, lrmssd, _ = extract_clean_features(sim.sample_window(test_applied=None))
                st.session_state.baseline = (hr, lrmssd)
                st.session_state.intake_done = True

        status_info = engine.check_status(excluded_tests=st.session_state.skipped_tests)
        last_log = engine.logs[-1].__dict__ if engine.logs else None

        with st.spinner("Thinking..."):
            reply = coach.generate_reply(
                history=st.session_state.messages,
                user_message=user_input,
                probs=engine.probs,
                status_info=status_info,
                last_log=last_log,
            )
        st.session_state.messages.append({"role": "assistant", "content": reply})
        with st.chat_message("assistant"):
            st.write(reply)
        st.rerun()

with exp_col:
    st.subheader("Experiment Loop Runner")
    status_info = engine.check_status(excluded_tests=st.session_state.skipped_tests)
    st.write(f"**Completed Loops:** {len(engine.logs)} / {engine.max_loops} (min 2 before stopping)")

    if st.session_state.baseline:
        st.write(
            f"**Current Baseline:** HR `{st.session_state.baseline[0]:.1f} bpm` | "
            f"ln(RMSSD) `{st.session_state.baseline[1]:.3f}`"
        )

    if status_info["status"] == "continue":
        recommended = status_info["next_test"]
        chosen_test = st.selectbox(
            "Selected Session",
            options=list(TESTS.keys()),
            index=list(TESTS.keys()).index(recommended),
            format_func=lambda k: f"{k} — {TESTS[k]}",
        )

        btn_col1, btn_col2 = st.columns(2)
        with btn_col1:
            run_clicked = st.button("Run Test & Recheck", type="primary", use_container_width=True)
        with btn_col2:
            skip_clicked = st.button("Decline / Skip Test", use_container_width=True)

        if run_clicked:
            if not st.session_state.baseline:
                st.session_state.baseline = extract_clean_features(sim.sample_window())[:2]

            pre_feat = st.session_state.baseline
            post_hr, post_lrmssd, _ = extract_clean_features(sim.sample_window(test_applied=chosen_test))
            post_feat = (post_hr, post_lrmssd)

            engine.update_belief(chosen_test, pre_feat, post_feat)
            st.session_state.baseline = post_feat
            st.session_state.skipped_tests = []  # allow previously skipped tests in future loops if needed

            new_status = engine.check_status()
            last_log = engine.logs[-1].__dict__
            auto_msg = coach.generate_reply(
                history=st.session_state.messages,
                user_message=f"[Completed session: {chosen_test}]",
                probs=engine.probs,
                status_info=new_status,
                last_log=last_log,
            )
            st.session_state.messages.append({"role": "assistant", "content": auto_msg})
            st.rerun()

        if skip_clicked:
            if chosen_test not in st.session_state.skipped_tests:
                st.session_state.skipped_tests.append(chosen_test)
            alt_status = engine.check_status(excluded_tests=st.session_state.skipped_tests)
            skip_msg = coach.generate_reply(
                history=st.session_state.messages,
                user_message=f"I'd rather skip {chosen_test} right now. What else can we try?",
                probs=engine.probs,
                status_info=alt_status,
                last_log=engine.logs[-1].__dict__ if engine.logs else None,
            )
            st.session_state.messages.append({"role": "assistant", "content": skip_msg})
            st.rerun()
    else:
        st.success(
            f"**{status_info['status'].upper()}** — Leading estimate: **{status_info['cause']}** "
            f"({status_info['confidence']*100:.1f}%)"
        )

    if engine.logs:
        st.divider()
        st.subheader("Convergence Logs")
        st.dataframe([vars(r) for r in engine.logs], use_container_width=True)