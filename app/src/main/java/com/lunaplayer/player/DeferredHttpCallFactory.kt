package com.lunaplayer.player

import okhttp3.Call
import okhttp3.Request

/** One HTTP client per owner, initialized only on the first real call. */
internal class DeferredHttpCallFactory(create: () -> Call.Factory) : Call.Factory {
    private val delegate by lazy(create)

    override fun newCall(request: Request): Call = delegate.newCall(request)
}
