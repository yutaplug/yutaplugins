package com.github.yutaplug.fixes.embedplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Reads a file from [inner] a piece at a time. YouTube sends a file that's asked for whole barely faster than it plays,
 * and its pieces ten times as fast. For some of its apps' links it also refuses (403) everything after about the first
 * minute, and then a piece that only ends there too, so refused pieces are tried again smaller.
 */
internal class PieceSource(private val inner: DataSource, private val file: Factory) : DataSource {
    /** Made for one file. */
    class Factory(private val inner: DataSource.Factory) : DataSource.Factory {
        /** Whether the site refused the last piece asked for. */
        @Volatile
        var refused = false

        override fun createDataSource(): DataSource = PieceSource(inner.createDataSource(), this)
    }

    /**
     * A refused piece isn't an error yet: what's already loaded plays on first, and [StreamPlayer] looks at
     * [Factory.refused] once that runs out.
     */
    class Patience(private val file: Factory) : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if (isRefusal(info.exception)) 60 * 60 * 1000L else super.getRetryDelayMsFor(info)

        override fun getMinimumLoadableRetryCount(dataType: Int): Int =
            if (file.refused) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)
    }

    private var spec: DataSpec? = null

    /** Where the next byte is, and the end of what was asked for (or [C.LENGTH_UNSET]). */
    private var position = 0L
    private var end = C.LENGTH_UNSET.toLong()
    private var leftInPiece = 0L
    private var opened = false
    private var size = SIZE

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        val asked = dataSpec.length
        // YouTube's links say how long the file is.
        val known = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()
        end = if (asked != C.LENGTH_UNSET.toLong()) position + asked else known ?: C.LENGTH_UNSET.toLong()
        openPiece()
        return if (end == C.LENGTH_UNSET.toLong()) end else end - position
    }

    private fun openPiece() {
        val whole = spec!!
        while (true) {
            leftInPiece = if (end == C.LENGTH_UNSET.toLong()) size else Math.min(size, end - position)
            opened = true
            try {
                inner.open(whole.buildUpon().setPosition(position).setLength(leftInPiece).build())
                file.refused = false
                return
            } catch (e: HttpDataSource.HttpDataSourceException) {
                if (!isRefusal(e)) throw e
                if (size <= SMALLEST) {
                    file.refused = true
                    throw e
                }
                closePiece()
                size /= 4
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (end != C.LENGTH_UNSET.toLong() && position >= end) return C.RESULT_END_OF_INPUT
        if (leftInPiece == 0L) {
            closePiece()
            openPiece()
        }
        val count = inner.read(buffer, offset, Math.min(length.toLong(), leftInPiece).toInt())
        // Without a known size, the file ends where a piece comes short.
        if (count == C.RESULT_END_OF_INPUT) return count
        position += count
        leftInPiece -= count
        return count
    }

    private fun closePiece() {
        if (!opened) return
        opened = false
        inner.close()
    }

    override fun close() = closePiece()

    override fun getUri(): Uri? = inner.uri

    override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders

    override fun addTransferListener(listener: TransferListener) = inner.addTransferListener(listener)

    companion object {
        const val SIZE = 1024L * 1024
        private const val SMALLEST = 64L * 1024

        private fun isRefusal(error: Throwable) = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode == 403
    }
}
