package com.jing.sakura.compose.common

/** The leading edge fades only after the marquee's initial reading pause. */
internal fun shouldDrawMarqueeEdgeFade(scrolls: Boolean, marqueeStarted: Boolean): Boolean =
    scrolls && marqueeStarted
