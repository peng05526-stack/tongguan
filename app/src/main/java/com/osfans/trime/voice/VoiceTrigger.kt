// SPDX-FileCopyrightText: 2026 Yushu
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.voice

/**
 * 语音交互的开关与回调桥。
 *
 * 当前交互（彤管定制）：
 *  - 长按空格 -> 语音页出现、同一刻开始录音；
 *  - 松手不再结束录音，语音页继续收音，留着听；
 *  - 点红点（VoiceWindow 的圆钮）-> 结束并上屏；点取消 -> 丢弃回键盘。
 *
 * 因此 onLongPressRelease 目前【不再用于结束】——它由 KeyView 在手指抬起时调用，
 * VoiceWindow.onAttached() 已将其置空，置空即无副作用（安全调用）。
 * onFinish 保留供将来外部触发；active 标记语音页是否在显示中。
 */
object VoiceTrigger {
    /** 长按（语音键）手指抬起时调用；由输入法服务注册。 */
    var onLongPressRelease: (() -> Unit)? = null

    /** 语音会话是否处于激活状态（语音页显示中）。供输入法根视图兜底松手事件。 */
    @Volatile var active: Boolean = false

    /** 会话结束回调（松手 / 点红点 / 取消统一走这里）。 */
    var onFinish: (() -> Unit)? = null

    fun reset() {
        active = false
        onLongPressRelease = null
        onFinish = null
    }
}
