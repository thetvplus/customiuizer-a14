GENERATED FILE - DO NOT EDIT.
Source: backend/skills/atomic/android_memcg_intervals.skill.yaml
Source SHA-256: 9d2e05b87e2c8ac2ec4992a547574388d48d982e35217556025201dc81645e51
# Android 内存控制组用量、限制与事件

This reference is the portable Agent Skill projection of the source definition. Execute SQL with `perfetto_query.py`; bind declared scalar or JSON-array inputs through `--param`, load prerequisites through `--module`, and pass non-empty saved rows from prior steps through `--result`; dotted fields and numeric indexes select saved scalar values. Evaluate conditions and dependent Skill calls in the listed order.

## Overview

```yaml
name: android_memcg_intervals
version: '1.0'
type: atomic
category: memory
tier: B
```

## Metadata

```yaml
display_name: Android 内存控制组用量、限制与事件
description: 按进程、UID 或顶层 cgroup 查看 linux.cgroup 记录的用量、限制和累计事件。按生命周期裁剪，不跨层累加。
description_i18n:
  en: Inspect linux.cgroup memory usage, limits and cumulative events by process, UID or subtree. Process intervals stop at
    exit. Never sum nested groups.
icon: memory
tags:
- memory
- memcg
- cgroup
- oom
- pressure
```

## Triggers

```yaml
keywords:
  zh:
  - 内存控制组
  - memcg
  - cgroup
  - 内存上限
  - 内存限流
  en:
  - memcg
  - memory cgroup
  - memory.high
  - memory.max
  - memory.events
```

## Prerequisites

```yaml
modules:
- android.memory.memcg
```

## Inputs

```yaml
- name: process_name
  type: string
  required: false
  description: 精确进程名。指定时只返回该名称的进程级轨道，按 UPID 分开
- name: start_ts
  type: timestamp
  required: false
  description: 窗口起点（含，ns）
- name: end_ts
  type: timestamp
  required: false
  description: 窗口终点（不含，ns）
- name: max_rows
  type: integer
  required: false
  default: 100
  description: 按时间返回的区间数，最多 500 条
```

## Ordered execution

### 内存控制组可用性

- ID: `memcg_capability`
- Type: `atomic`
- SQL: [`../sql/android_memcg_intervals/memcg_capability.sql`](../sql/android_memcg_intervals/memcg_capability.sql)

```yaml
id: memcg_capability
type: atomic
display:
  level: detail
  layer: overview
  title: 内存控制组采集状态
  columns:
  - name: status
    label: 状态
    type: string
save_as: memcg_capability
```
### 内存控制组采样区间

- ID: `memory_intervals`
- Type: `atomic`
- SQL: [`../sql/android_memcg_intervals/memory_intervals.sql`](../sql/android_memcg_intervals/memory_intervals.sql)

```yaml
id: memory_intervals
type: atomic
condition: memcg_capability.data[0]?.status === 'available'
display:
  level: key
  layer: list
  title: 内存控制组用量、限制与累计事件
  columns:
  - name: level
    label: 层级
    type: string
  - name: subtree
    label: 子树
    type: string
  - name: uid
    label: UID
    type: number
  - name: upid
    label: UPID
    type: number
  - name: process_name
    label: 进程
    type: string
  - name: track_id
    label: 轨道 ID
    type: number
  - name: start_ts
    label: 起点
    type: timestamp
  - name: dur_ns
    label: 覆盖时长
    type: duration
    unit: ns
  - name: counter_key
    label: 计数器
    type: string
  - name: value
    label: 采样值
    type: number
  - name: unit
    label: 单位
    type: string
  - name: is_unlimited
    label: 无限制
    type: number
save_as: memory_intervals
```
## Output and evidence contract

```yaml
format: structured
```
