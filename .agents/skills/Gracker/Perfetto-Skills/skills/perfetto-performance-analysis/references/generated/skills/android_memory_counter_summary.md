GENERATED FILE - DO NOT EDIT.
Source: backend/skills/atomic/android_memory_counter_summary.skill.yaml
Source SHA-256: ec0acbd2b0bc33782f6f01d1cdec0c78998501f9dabebf56e136ee02290d1fa0
# Android 进程内存计数器趋势

This reference is the portable Agent Skill projection of the source definition. Execute SQL with `perfetto_query.py`; bind declared scalar or JSON-array inputs through `--param`, load prerequisites through `--module`, and pass non-empty saved rows from prior steps through `--result`; dotted fields and numeric indexes select saved scalar values. Evaluate conditions and dependent Skill calls in the listed order.

## Overview

```yaml
name: android_memory_counter_summary
version: '1.0'
type: atomic
category: memory
tier: B
```

## Metadata

```yaml
display_name: Android 进程内存计数器趋势
description: 按进程实例和轨道统计 RSS、Swap、堆、图形和引用计数。仅在有值的时间内加权，首个样本前的值未知。
description_i18n:
  en: Memory counters by process instance and track. Time-weighted means exclude time before the first sample.
icon: memory
tags:
- memory
- rss
- swap
- heap
- counter
- atomic
```

## Triggers

```yaml
keywords:
  zh:
  - 内存计数器
  - 内存变化
  - 时间加权内存
  en:
  - memory counters
  - weighted rss
  - memory trends
```

## Prerequisites

```yaml
required_tables:
- process
- process_counter_track
- counter
```

## Inputs

```yaml
- name: process_name
  type: string
  required: true
  description: 精确进程名，不合并同名进程的不同实例
- name: start_ts
  type: timestamp
  required: false
  description: 窗口起点（含，ns）
- name: end_ts
  type: timestamp
  required: false
  description: 窗口终点（不含，ns）
```

## Ordered execution

### 内存计数器时间加权均值与净变化

- ID: `memory_counter_trends`
- Type: `atomic`
- SQL: [`../sql/android_memory_counter_summary/memory_counter_trends.sql`](../sql/android_memory_counter_summary/memory_counter_trends.sql)

```yaml
id: memory_counter_trends
type: atomic
display:
  level: detail
  layer: list
  title: 进程内存计数器（按有值时长加权）
  columns:
  - name: process_name
    label: 进程
    type: string
  - name: upid
    label: UPID
    type: number
  - name: track_id
    label: 轨道 ID
    type: number
  - name: counter_name
    label: 计数器
    type: string
  - name: unit
    label: 单位
    type: string
  - name: samples
    label: 窗口内采样数
    type: number
  - name: start_ts
    label: 覆盖起点
    type: timestamp
  - name: end_ts
    label: 覆盖终点
    type: timestamp
  - name: covered_ns
    label: 有值时长
    type: duration
    unit: ns
    format: duration_ms
  - name: start_value
    label: 起始值
    type: number
  - name: min_value
    label: 最小值
    type: number
  - name: weighted_avg
    label: 时间加权均值
    type: number
  - name: max_value
    label: 最大值
    type: number
  - name: end_value
    label: 结束值
    type: number
  - name: net_delta
    label: 净变化
    type: number
save_as: memory_counter_trends
```
## Output and evidence contract

```yaml
format: structured
```
