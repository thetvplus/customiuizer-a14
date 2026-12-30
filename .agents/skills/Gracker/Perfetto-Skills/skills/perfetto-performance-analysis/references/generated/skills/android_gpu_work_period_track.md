GENERATED FILE - DO NOT EDIT.
Source: backend/skills/atomic/android_gpu_work_period_track.skill.yaml
Source SHA-256: 5410fa03ce86abc172d1a67691167803205b8411c18d1ec38f5abe6307564013
# GPU Work Period

This reference is the portable Agent Skill projection of the source definition. Execute SQL with `perfetto_query.py`; bind declared scalar or JSON-array inputs through `--param`, load prerequisites through `--module`, and pass non-empty saved rows from prior steps through `--result`; dotted fields and numeric indexes select saved scalar values. Evaluate conditions and dependent Skill calls in the listed order.

## Overview

```yaml
name: android_gpu_work_period_track
version: '1.1'
type: atomic
category: gpu
tier: B
```

## Metadata

```yaml
display_name: GPU Work Period
description: 按 UID 和 GPU 区分工作区间长度与实际活跃时长，缺失活跃时长时保留空值
description_i18n:
  en: GPU work periods by UID and GPU, separating elapsed time from recorded active time.
icon: memory
tags:
- gpu
- work_period
- power
- wattson
- atomic
```

## Prerequisites

```yaml
modules:
- android.gpu.work_period
```

## Inputs

```yaml
- name: package
  type: string
  required: false
- name: start_ts
  type: timestamp
  required: false
- name: end_ts
  type: timestamp
  required: false
```

## Ordered execution

### GPU 工作区间与活跃时长

- ID: `gpu_work`
- Type: `atomic`
- SQL: [`../sql/android_gpu_work_period_track/gpu_work.sql`](../sql/android_gpu_work_period_track/gpu_work.sql)

```yaml
id: gpu_work
type: atomic
display:
  level: detail
  layer: list
  title: GPU Work Period 区间
  columns:
  - name: ts
    label: 起始
    type: timestamp
  - name: active_ns
    label: GPU 活跃时长
    type: duration
    unit: ns
    format: duration_ms
  - name: gpu_id
    label: GPU ID
    type: number
  - name: dur_ms
    label: 区间长度(ms)
    type: duration
    format: duration_ms
  - name: uid
    label: UID
    type: number
```
