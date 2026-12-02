package ru.safeclean.core

data class StorageCapacity(val totalBytes: Long, val freeBytes: Long) {
    init {
        require(totalBytes > 0 && freeBytes in 0..totalBytes)
    }

    val usedBytes: Long get() = totalBytes - freeBytes
    val usedFraction: Float get() = (usedBytes.toDouble() / totalBytes).toFloat()
}
