package com.jarvis.ai

interface TokenCallback { fun onToken(bytes: ByteArray): Boolean }

class LlamaBridge {
    companion object { init { System.loadLibrary("jarvis") } }
    external fun nativeLoad(path: String): Long
    external fun nativeFree(handle: Long)
    external fun nativeStop()
    external fun nativeGenerate(
        handle: Long, roles: Array<String>, contents: Array<ByteArray>,
        maxTokens: Int, nCtx: Int, threads: Int, cb: TokenCallback
    ): String
}
