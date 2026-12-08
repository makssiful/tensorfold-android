package com.thinkoff.tensorfold.engine

/**
 * Direct JNI bridge to `libtfqwen4_jni.so` (tools/android/tfqwen4_jni.c + libtfqwen4.a).
 * All session calls for one handle must be serialized on a single thread.
 */
object NativeBridge {
    interface TokenCallback {
        /** Called from native code with a complete UTF-8 token piece; return true to stop generation. */
        fun onTokenBytes(utf8: ByteArray): Boolean
    }

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("tfqwen4_jni")
            isLoaded = true
        } catch (t: Throwable) {
            isLoaded = false
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    @JvmStatic
    external fun nativeSetEnv(key: String, value: String, overwrite: Boolean)

    @JvmStatic
    external fun nativeOpen(
        modelDir: String,
        contextTokens: Int,
        outMetrics: DoubleArray,
        outCounts: LongArray,
        outError: Array<String?>,
    ): Long

    @JvmStatic
    external fun nativeChat(
        handle: Long,
        promptUtf8: ByteArray,
        maxNewTokens: Int,
        temperature: Float,
        callback: TokenCallback?,
        outMetrics: DoubleArray,
        outCounts: LongArray,
        outError: Array<String?>,
    ): Int

    @JvmStatic
    external fun nativePrime(
        handle: Long,
        outMetrics: DoubleArray,
        outCounts: LongArray,
        outError: Array<String?>,
    ): Int

    @JvmStatic
    external fun nativeReset(handle: Long): Int

    @JvmStatic
    external fun nativeClose(handle: Long)

    @JvmStatic
    external fun nativeGreedy(
        modelDir: String,
        promptIds: IntArray,
        outIds: IntArray,
        contextTokens: Int,
        outMetrics: DoubleArray,
        outCounts: LongArray,
        outError: Array<String?>,
    ): Int

    @JvmStatic
    external fun nativeProbeDevice(
        outLongs: LongArray,
        outStrings: Array<String?>,
    ): Int

    @JvmStatic
    external fun nativeMemoryRss(outBytes: LongArray)
}
