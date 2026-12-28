package com.transfer.flash.core.transfer.chunked

/**
 * Converts a resume done-set between chunk sizes (TP-01).
 *
 * Chunk indexes are only bytes in the chunk size they were recorded in. A transfer resumed under another performance
 * profile (16 KiB vs 64 KiB) would otherwise skip the wrong byte prefix and fail its whole-file SHA-256.
 */
public object ChunkUnits {

    /**
     * Re-expresses [indexes], recorded in [fromSize]-byte chunks of a [totalBytes] file, as [toSize]-byte chunks. A
     * target chunk is done only when every byte it covers lies inside done source chunks, so the result never claims a
     * byte the source set did not confirm. Returns sorted, distinct indexes; empty when any argument is unusable.
     */
    public fun convert(indexes: Collection<Int>, fromSize: Int, toSize: Int, totalBytes: Long): List<Int> {
        if (fromSize <= 0 || toSize <= 0 || totalBytes <= 0L || indexes.isEmpty()) return emptyList()
        val fromTotal = (totalBytes + fromSize - 1) / fromSize
        if (fromTotal > ReceivePipeline.MAX_TOTAL_CHUNKS) return emptyList()
        val sourceCount = fromTotal.toInt()
        val done = BooleanArray(sourceCount)
        for (index in indexes) if (index in 0 until sourceCount) done[index] = true
        if (fromSize == toSize) return (0 until sourceCount).filter { done[it] }
        // prefix[i] = number of done source chunks before i, so a range check is O(1).
        val prefix = IntArray(sourceCount + 1)
        for (i in 0 until sourceCount) prefix[i + 1] = prefix[i] + if (done[i]) 1 else 0
        val toTotal = (totalBytes + toSize - 1) / toSize
        if (toTotal > ReceivePipeline.MAX_TOTAL_CHUNKS) return emptyList()
        val result = ArrayList<Int>()
        for (target in 0 until toTotal.toInt()) {
            val start = target.toLong() * toSize
            val endExclusive = minOf(start + toSize, totalBytes)
            val first = (start / fromSize).toInt()
            val last = ((endExclusive - 1) / fromSize).toInt()
            if (prefix[last + 1] - prefix[first] == last - first + 1) result += target
        }
        return result
    }
}
