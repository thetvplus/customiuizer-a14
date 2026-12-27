package com.android.systemui.shared.recents.model

class Task(val key: TaskKey=TaskKey()) {
    class TaskKey(var id: Int=7, var windowingMode: Int=1)
    var grouped=false
    fun hasMultipleTasks()=grouped
}

class TaskStack(val stackTasks: ArrayList<Task>)
