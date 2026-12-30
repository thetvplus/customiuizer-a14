# GPU and rendering

## Purpose

Explain application rendering, GPU work, SurfaceFlinger consumption/composition, fences, refresh behavior, and presentation delay.

## Inputs

Require a trace, target process/layer, frame or time range, and display context.

## Availability gate

Confirm app/SF frame signals, GPU tracks or counters, fence data, refresh-rate evidence, and target layer identity.

## Evidence sequence

Measure app production with [GPU analysis](../generated/skills/gpu_analysis.md)
and compositor consumption with [SurfaceFlinger analysis](../generated/skills/surfaceflinger_analysis.md).
Use [fence decomposition](../generated/skills/fence_wait_decomposition.md) for
acquire/present/release waits; check buffer lifecycle, composition path, VRR,
and actual presentation before assigning responsibility.

Read [GPU work periods](../generated/skills/android_gpu_work_period_track.md)
as UID-level observations. `dur` is the elapsed period in ns. `active_ns`
comes from `thread_dur` and can be absent. Select by period start and keep
the complete period. Do not prorate active time across a clipped window or
duplicate it across processes sharing a UID. Keep clock domains separate.
A nonzero clock cannot establish that work ran.

For [GPU timeline diagnostics](../generated/skills/gpu_v57_ai_diagnostics.md),
check the scope of recorded activity. Overlapping queues need a union per GPU.
Inspect track types before calling an activity union hardware busy time.
Host Vulkan events or vendor wrappers can inflate it. Treat missing tracks
as missing evidence and fence waits as including queueing.

## Interpretation boundaries

Do not assign GPU responsibility from long app frames without GPU evidence. Keep producer, consumer, compositor, HWC, and display boundaries distinct.

## Deep dives

Follow the detected pipeline and the first verified late anchor or fence.

## Report requirements

Report pipeline stage, layer/frame identity, late interval, supported responsibility, evidence IDs, and limitations.
