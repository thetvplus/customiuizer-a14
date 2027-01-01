# Choosing Android trace signals

Start with the symptom, app process and device version. Explain what must
be enabled for the next capture. A configured source can produce no samples.
Inspect trace loss, permissions and actual target coverage after recording.

| Question | Signals to request | What remains unknown |
| --- | --- | --- |
| Late frames | FrameTimeline, app tracing, graphics, view, scheduler switches and wakeups | A custom graphics loop can lack toolkit frames. Check its presentation path. |
| Compose work | Compose runtime tracing and a system trace with composition tracing enabled | Phase events alone cannot identify a function. |
| CPU or Binder waits | Scheduler events, blocked reasons, Binder transactions and replies | Missing wakeups leave causal links unresolved. |
| RSS, swap or GC | Process stats polling, RSS changes, system memory counters, ART tracing | Object retainers require a managed heap graph. Native allocation stacks need heapprofd. |
| GPU | Device-supported render stages, work periods, fences and frequency tracks | Clock samples alone cannot establish active time. |

For a baseline and a candidate, match the workload, process role and window.
Include time before and after the symptom, then verify the buffer retained
both ends. Keep recordings local and share only the evidence needed.

## Compose function markers

Follow the [Android composition tracing guide](https://developer.android.com/develop/ui/compose/tooling/tracing).
Add `androidx.compose.runtime:runtime-tracing` to the app module with a
version compatible with the app's Compose BOM. For performance measurements,
use a profileable, non-debuggable build and keep compiler-generated tracing
strings in that build. In Android Studio Profiler, record a System Trace
while reproducing the interaction. Look for names such as
`Feed (Feed.kt:42)` inside Compose work. A fixed name prefix is unnecessary.

For a manual terminal capture, follow the Android guide's additional
tracing-perfetto dependencies, app tracing broadcast and `track_event`
data source setup. Keep the tracing binary out of production builds. An
atrace category alone cannot enable composition tracing. Do not prescribe
an `app` category or a debuggable build as a prerequisite. Higher-overhead
recomposition tracing for state reads and writes is a separate diagnostic.
