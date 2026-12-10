package ru.safeclean.core

fun estimateRemainingMillis(elapsedMillis: Long, completedWork: Long, totalWork: Long): Long? {
    if (elapsedMillis < 1_000 || completedWork <= 0 || completedWork >= totalWork) return null
    return (elapsedMillis.toDouble() / completedWork * (totalWork - completedWork)).toLong()
}
