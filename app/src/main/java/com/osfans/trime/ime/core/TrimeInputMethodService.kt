/*
 * 彤管（本 fork 修改，非上游原样）
 *
 * 已修改：2026-12-11
 * 上游：https://github.com/osfans/trime （GPL-3.0-or-later）
 * 本 fork：https://github.com/peng05526-stack/tongguan-rime
 * 修改内容见仓库根目录 MODIFICATIONS.md
 */
/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.app.Dialog
import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.widget.TextView
import android.widget.Toast
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.core.KeyModifiers
import com.osfans.trime.core.KeyValue
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.voice.AsrHolder
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.prefs.PreferenceDelegateProvider
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.composition.CandidatesView
import com.osfans.trime.ime.keyboard.InputFeedbackManager
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.util.any
import com.osfans.trime.util.findSectionFrom
import com.osfans.trime.util.forceShowSelf
import com.osfans.trime.util.monitorCursorAnchor
import com.osfans.trime.util.styledFloat
import com.osfans.trime.ui.main.MainActivity
import com.osfans.trime.ui.main.YushuModelsActivity
import com.osfans.trime.voice.NumberMemory
import com.osfans.trime.voice.PredictionStore
import com.osfans.trime.voice.VoiceWindow
import com.osfans.trime.voice.YushuSchema
import com.osfans.trime.voice.YushuSync
import com.osfans.trime.voice.VoiceTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.systemservices.clipboardManager
import splitties.systemservices.inputMethodManager
import timber.log.Timber

/** [輸入法][InputMethodService]主程序  */

open class TrimeInputMethodService : LifecycleInputMethodService() {
    private lateinit var rime: RimeSession
    private val jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    private val prefs = AppPrefs.defaultInstance()
    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private lateinit var lastKnownConfig: Configuration
    private var inputView: InputView? = null
    private var candidatesView: CandidatesView? = null

    /**
     * Set when the framework asked for the input view before the theme was ready.
     * [onCreateInputView] returned null then, and the window can stay up for the whole
     * session without asking again, which is exactly how the IME comes up after a reboot.
     */
    private var inputViewDeferred = false

    /**
     * Editor state that [onStartInputView] could not hand to [InputView.startInput]
     * because the view did not exist yet. Replayed once the deferred view is built.
     */
    private var pendingEditorInfo: EditorInfo? = null
    private val navBarManager = NavigationBarManager()
    private val inputDeviceManager = InputDeviceManager { useVirtualKeyboard, useCandidatesView ->
        postRimeJob {
            setCandidatePagingMode(useCandidatesView)
        }
        currentInputConnection?.monitorCursorAnchor(useCandidatesView)
        val scope = themeScope ?: return@InputDeviceManager
        window.window?.let {
            navBarManager.evaluate(it, useVirtualKeyboard, scope.colors)
        }
    }
    private val rimeIntentReceiver = RimeIntentReceiver()

    private var lastCommittedText: String = ""

    private var composingText: String = ""

    private var cursorUpdateIndex = 0

    private val recreateInputViewPrefs: Array<PreferenceDelegate<*>> = arrayOf(
        prefs.keyboard.expandKeypressArea,
        prefs.keyboard.hideKeySymbol,
        prefs.keyboard.hideKeyHint,
        prefs.keyboard.hideInputBar,
        prefs.advanced.ignoreSystemGestureInsets,
    )

    private val themeScope: ThemeScope?
        get() = ColorManager.currentScope()

    @Keep
    private val recreateInputViewListener =
        PreferenceDelegate.OnChangeListener<Any> { _, _ ->
            themeScope?.let { replaceInputView(it) }
        }

    @Keep
    private val recreateCandidatesViewListener =
        PreferenceDelegateProvider.OnChangeListener {
            themeScope?.let { replaceCandidateView(it) }
        }

    /**
     * The floating keyboard is switched in place, so the view does not have to
     * be rebuilt when the portrait preference changes.
     */
    @Keep
    private val floatingKeyboardListener =
        PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
            ContextCompat.getMainExecutor(this).execute {
                inputView?.updateFloatingMode()
            }
        }

    @Keep
    private val onThemeChangeListener =
        ThemeManager.OnThemeChangeListener {
            themeScope?.let { replaceInputViews(it) }
        }

    @Keep
    private val onColorChangeListener =
        ColorManager.OnColorChangeListener {
            ContextCompat.getMainExecutor(this).execute {
                // A scheme-only change restyles the tree in place; theme
                // switches rebuild it through onThemeChangeListener.
                val scope = themeScope ?: return@execute
                inputView?.refreshColors()
                candidatesView?.refreshColors()
                window.window?.let {
                    navBarManager.evaluate(it, inputDeviceManager.useVirtualKeyboard, scope.colors)
                }
            }
        }

    private fun postJob(
        scope: CoroutineScope,
        block: suspend () -> Unit,
    ): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) { block() }
        jobs.trySend(job)
        return job
    }

    /**
     * Post a rime operation to [jobs] to be executed
     *
     * Unlike `rime.runOnReady` or `rime.launchOnReady` where
     * subsequent operations can start if the prior operation is not finished (suspended),
     * [postRimeJob] ensures that operations are executed sequentially.
     */
    fun postRimeJob(block: suspend RimeApi.() -> Unit) = postJob(rime.lifecycleScope) { rime.runOnReady(block) }

    private suspend fun updateRimeOption(api: RimeApi) {
        try {
            api.setRuntimeOption("soft_cursor", prefs.keyboard.useSoftCursor.getValue()) // 軟光標
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private fun registerReceiver() {
        val intentFilter =
            IntentFilter().apply {
                addAction(RimeIntentReceiver.ACTION_DEPLOY)
                addAction(RimeIntentReceiver.ACTION_SYNC_USER_DATA)
            }
        ContextCompat.registerReceiver(
            this,
            rimeIntentReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onCreate() {
        rime = RimeDaemon.createSession(javaClass.name)
        lifecycleScope.launch {
            jobs.consumeEach { it.join() }
        }
        lifecycleScope.launch {
            rime.run { messageFlow }.collect {
                handleRimeMessage(it)
            }
        }
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        prefs.floatingKeyboard.portraitFloat.registerOnChangeListener(floatingKeyboardListener)
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        // ensure theme and color managers are initialized after rime is ready
        lifecycleScope.launch {
            rime.runOnReady {
                ThemeManager.init(resources.configuration)
                ThemeManager.addOnChangedListener(onThemeChangeListener)
                ColorManager.addOnChangedListener(onColorChangeListener)
                // Views must be created on the main thread; whenReady runs on the Rime scope.
                withContext(Dispatchers.Main.immediate) {
                    createDeferredInputViewIfNeeded()
                }
            }
        }
        InputFeedbackManager.init(this)
        registerReceiver()
        super.onCreate()
        Timber.d("onCreate")
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        lastKnownConfig = Configuration(resources.configuration)
    }

    private fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.CommitTextMessage -> {
                if (!it.data.text.isNullOrEmpty()) {
                    commitText(it.data.text)
                }
            }

            is RimeMessage.InlinePreeditMessage -> {
                updateComposingText(it.data)
            }

            is RimeMessage.KeyMessage ->
                it.data.let msg@{
                    if (it.isVirtual) {
                        when (it.value.value) {
                            RimeKeyMapping.RimeKey_Return ->
                                if (it.modifiers.isReturnChord()) {
                                    sendDownUpKeyEvent(
                                        it.value.keyCode,
                                        it.modifiers.metaState or meta(
                                            alt = it.modifiers.alt,
                                            shift = it.modifiers.shift,
                                            ctrl = it.modifiers.ctrl,
                                            meta = it.modifiers.meta,
                                        ),
                                    )
                                } else {
                                    handleReturnKey()
                                }

                            else -> {
                                val keyCode = it.value.keyCode
                                if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                                    // recognized keyCode
                                    sendDownUpKeyEvent(
                                        keyCode,
                                        it.modifiers.metaState or meta(
                                            alt = it.modifiers.alt,
                                            shift = it.modifiers.shift,
                                            ctrl = it.modifiers.ctrl,
                                            meta = it.modifiers.meta,
                                        ),
                                    )
                                    if (it.modifiers.ctrl && keyCode == KeyEvent.KEYCODE_C) clearTextSelection()
                                } else {
                                    if (it.value.value > 0) {
                                        runCatching {
                                            commitText(Character.toString(it.value.value))
                                        }.getOrElse { t -> Timber.w(t, "Unhandled Virtual KeyEvent: $it") }
                                    } else {
                                        Timber.w("Unhandled Virtual KeyEvent: $it")
                                    }
                                }
                            }
                        }
                    } else {
                        val keyCode = it.value.keyCode
                        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                            // recognized keyCode
                            val eventTime = SystemClock.uptimeMillis()
                            if (it.modifiers.release) {
                                sendUpKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            } else {
                                sendDownKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            }
                        } else {
                            if (!it.modifiers.release && it.value.value > 0) {
                                runCatching {
                                    commitText(Character.toString(it.value.value))
                                }.getOrElse { t -> Timber.w(t, "Unhandled Rime KeyEvent: $it") }
                            } else {
                                Timber.w("Unhandled Rime KeyEvent: $it")
                            }
                        }
                    }
                }

            is RimeMessage.DeployMessage -> {
                if (it.data == RimeMessage.DeployMessage.State.Success) {
                    // The deployment may have refreshed the current theme's artifact.
                    val themeId = ThemeManager.prefs.selectedTheme.getValue()
                    lifecycleScope.launch { ThemeManager.selectTheme(themeId) }
                }
            }

            else -> {}
        }
    }

    private fun replaceInputView(scope: ThemeScope): InputView {
        val newInputView = InputView(this, rime, scope)
        setInputView(newInputView)
        inputDeviceManager.setInputView(newInputView)
        inputView = newInputView
        return newInputView
    }

    private fun replaceCandidateView(scope: ThemeScope): CandidatesView {
        val newCandidatesView = CandidatesView(this, rime, scope)
        contentView.removeView(candidatesView)
        contentView.addView(newCandidatesView)
        inputDeviceManager.setCandidatesView(newCandidatesView)
        candidatesView = newCandidatesView
        if (decorLocationUpdated) {
            candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
        } else {
            candidatesView?.updateCursorAnchor(contentSize)
        }
        return newCandidatesView
    }

    private fun replaceInputViews(scope: ThemeScope) {
        navBarManager.evaluate(window.window!!, inputDeviceManager.useVirtualKeyboard, scope.colors)
        replaceInputView(scope)
        replaceCandidateView(scope)
        inputView?.updateEnterKeyLabel(currentInputEditorInfo)
    }

    /**
     * Builds the input view that [onCreateInputView] had to skip because the theme was
     * still loading. The framework already believes the input view is shown, so it will
     * not ask again while the window stays up — without this the window stays empty.
     */
    private fun createDeferredInputViewIfNeeded() {
        if (!inputViewDeferred) return
        val scope = themeScope ?: return
        inputViewDeferred = false
        Timber.d("Theme is ready, creating the deferred input view")
        replaceInputViews(scope)
        // An editor was already focused while the view was missing, so its state never
        // reached the view: without replaying it the keyboard would keep the default
        // layout instead of the one the editor asks for.
        pendingEditorInfo?.let { info ->
            pendingEditorInfo = null
            Timber.d("Replaying the editor state skipped while the view was missing")
            inputView?.startInput(info, restarting = false)
        }
        // The framework may have already laid the window out while the view was
        // missing, so ask it to re-evaluate instead of waiting for the next focus change.
        updateInputViewShown()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Built keyboards are rebuildable at any time, so any memory pressure is a good
        // moment to drop the ones that are not currently shown.
        inputView?.trimMemory()
    }

    override fun onDestroy() {
        InputFeedbackManager.destroy()
        inputView = null
        pendingEditorInfo = null
        recreateInputViewPrefs.forEach {
            it.unregisterOnChangeListener(recreateInputViewListener)
        }
        prefs.floatingKeyboard.portraitFloat.unregisterOnChangeListener(floatingKeyboardListener)
        prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        ColorManager.removeOnChangedListener(onColorChangeListener)
        super.onDestroy()
        unregisterReceiver(rimeIntentReceiver)
        RimeDaemon.destroySession(javaClass.name)
    }

    private fun handleReturnKey() {
        val info = currentInputEditorInfo
        val action = EditorEnterAction.resolve(info.inputType, info.imeOptions, info.actionId, info.actionLabel)
        if (action == null) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else {
            currentInputConnection.performEditorAction(action)
        }
    }

    /**
     * https://github.com/fcitx5-android/fcitx5-android/blob/fe3a618c8fd18842305d2f8ec2880fcc67ec1679/app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt#L523-#L547
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        postRimeJob { clearComposition() }
        val keyboardUiModeMask = ActivityInfo.CONFIG_KEYBOARD or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            ActivityInfo.CONFIG_UI_MODE
        val diff = lastKnownConfig.diff(newConfig)
        Timber.d("onConfigurationChanged diff=$diff")
        if (diff and keyboardUiModeMask != diff) {
            super.onConfigurationChanged(newConfig)
        }
        lastKnownConfig.setTo(newConfig)
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] =
            if (inputDeviceManager.useVirtualKeyboard && inputView?.isFloatingKeyboardActive != true) {
                inputViewLocation[1].toFloat()
            } else {
                contentView.height.toFloat()
            }
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private val anchorPosition = RectF()

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        val bounds = info.getCharacterBounds(0)
        // update anchorPosition
        if (bounds == null) {
            // composing is disabled in target app or trime settings
            // use the position of the insertion marker instead
            anchorPosition.top = info.insertionMarkerTop
            anchorPosition.left = info.insertionMarkerHorizontal
            anchorPosition.bottom = info.insertionMarkerBottom
            anchorPosition.right = info.insertionMarkerHorizontal
        } else {
            // for different writing system (e.g. right to left languages),
            // we have to calculate the correct RectF
            val horizontal = if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition.top = bounds.top
            anchorPosition.left = horizontal
            anchorPosition.bottom = bounds.bottom
            anchorPosition.right = horizontal
        }
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            candidatesView?.updateCursorAnchor(contentSize)
            return
        }
        info.matrix.mapRect(anchorPosition)
        val (dX, dY) = decorLocation
        anchorPosition.offset(-dX, -dY)
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        cursorUpdateIndex += 1
        // 2026-12-11：记住「有没有选中文本」，updateComposingText 就不必每词去问
        // InputConnection（WebView 里那是跨进程同步 IPC，很贵）。
        hasSelection = newSelStart != newSelEnd
        handleCursorUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd, cursorUpdateIndex)
        inputView?.updateSelection(newSelStart, newSelEnd)
    }

    private fun handleCursorUpdate(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
        updateIndex: Int,
    ) {
        if (newSelStart != newSelEnd) return
        if (candidatesStart == candidatesEnd) return
        if (newSelStart in candidatesStart..candidatesEnd) {
            val position = newSelStart - candidatesStart
            if (position != composingText.length) {
                postRimeJob {
                    if (updateIndex != cursorUpdateIndex) return@postRimeJob
                    Timber.d("handleCursorUpdate: move rime cursor to $position")
                    moveCursorPos(position)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: clear composition")
            postRimeJob {
                clearComposition()
            }
        }
    }

    private val inputViewLocation = intArrayOf(0, 0)
    private val floatingKeyboardBounds = Rect()

    val isFloatingKeyboardActive: Boolean
        get() = inputView?.isFloatingKeyboardActive == true

    /**
     * Re-evaluates the IME window insets. A floating keyboard moves without
     * changing the window size, so a layout pass is needed for the system to
     * pick up the new touchable region.
     */
    fun requestInputViewInsetsUpdate() {
        decorLocationUpdated = false
        inputView?.requestLayout()
    }

    fun requestFloatingMode(floating: Boolean) {
        inputView?.setFloatingMode(floating)
    }

    override fun onComputeInsets(outInsets: Insets) {
        val view = inputView
        val hasFloatingBounds =
            inputDeviceManager.useVirtualKeyboard &&
                view?.getFloatingKeyboardBounds(floatingKeyboardBounds) == true &&
                !floatingKeyboardBounds.isEmpty
        if (hasFloatingBounds) {
            // The card is an overlay: reporting no covered area keeps the app
            // from panning while the card is dragged. Only the card and any
            // visible popup are touchable.
            outInsets.apply {
                contentTopInsets = decorView.height
                visibleTopInsets = decorView.height
                touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                touchableRegion.set(floatingKeyboardBounds)
            }
        } else if (inputDeviceManager.useVirtualKeyboard) {
            view?.keyboardView?.getLocationInWindow(inputViewLocation)
            outInsets.apply {
                contentTopInsets = inputViewLocation[1]
                visibleTopInsets = inputViewLocation[1]
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        } else {
            val n = decorView.findViewById<View>(android.R.id.navigationBarBackground)?.height ?: 0
            val h = decorView.height - n
            outInsets.apply {
                contentTopInsets = h
                visibleTopInsets = h
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

    // always show InputView since we delegate CandidatesView's visibility to it
    @SuppressLint("MissingSuperCall")
    override fun onEvaluateInputViewShown() = true

    fun superEvaluateInputViewShown() = super.onEvaluateInputViewShown()

    override fun onCreateInputView(): View? {
        Timber.d("onCreateInputView")
        val scope = themeScope
        if (scope == null) {
            Timber.w("ThemeScope is not ready yet; deferring input view creation")
            inputViewDeferred = true
            return null
        }
        replaceInputViews(scope)
        // We will call `setInputView` by ourselves. This is fine.
        return null
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        val inputArea = contentView.findViewById<FrameLayout>(android.R.id.inputArea)
        inputArea.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        view.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
    }

    override fun onConfigureWindow(
        win: Window,
        isFullscreen: Boolean,
        isCandidatesOnly: Boolean,
    ) {
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onStartInput(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        composingText = ""
        // 彤管：切走输入框时若算式面板还开着，安全关回键盘
        inputView?.closeCalcWindowIfOpen()
        // 换了输入框，预测上下文重新开始
        PredictionStore.resetContext()
        // 彤管：把默认方案切到雾凇（只在第一次生效，之后不再改写）
        if (YushuSchema.ensureRimeIce()) postRimeJob { deploy() }
        // 彤管：顺手把预测表/常用短语和服务器对一次（内部 5 分钟节流，后台线程），并合并电脑的词频快照
        Thread {
            PredictionStore.warmUp()
            // 彤管：词频快照合并推迟 10 秒，避开进输入框后的首键，避免抢 rime 按键队列
            if (YushuSync.pullUserdbSnapshot()) mainHandler.postDelayed({ postRimeJob { syncUserData() } }, 10_000L)
        }.apply { isDaemon = true }.start()
        YushuSync.syncAsync()
        // 彤管：开局部署词库没有任何进度——词库没装就提示用户去装（已装则不打扰）
        val dictMarker = java.io.File(DataManager.sharedDataDir, "rime_ice.dict.yaml")
        if (!dictMarker.exists()) {
            mainHandler.post {
                val toast =
                    Toast.makeText(
                        this,
                        "词库未安装，点此去安装",
                        Toast.LENGTH_LONG,
                    )
                toast.view?.let { v ->
                    v.findViewById<TextView>(android.R.id.message)?.setOnClickListener {
                        val intent =
                            Intent(this, YushuModelsActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        startActivity(intent)
                        toast.cancel()
                    }
                }
                toast.show()
            }
        }
        Timber.d("onStartInput: restarting=$restarting")
        val isNullType = attribute.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        postRimeJob {
            if (restarting) {
                // when input restarts in the same editor, clear previous composition
                clearComposition()
            }
            setNullInputType(isNullType)
        }
    }

    private val inlineSuggestions by prefs.general.inlineSuggestions

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!inlineSuggestions || !inputDeviceManager.useVirtualKeyboard) return null
        val colors = themeScope?.colors ?: return null
        return InlineSuggestions.createRequest(this, colors)
    }

    @SuppressLint("NewApi")
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inputDeviceManager.useVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    override fun onStartInputView(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        Timber.d("onStartInputView: restarting=$restarting")
        // A previous startup may have been refused before the storage became reachable
        // (for example right after a reboot); this is the point where trying again is
        // both cheap and most likely to succeed.
        RimeDaemon.ensureRimeStarted()
        // 彤管：键盘显示后后台预热语音引擎，避免长按时重新加载模型
        AsrHolder.warmUpAsync(this)
        InputFeedbackManager.startInput()
        postRimeJob {
            updateRimeOption(this)
        }
        val (useVirtualKeyboard, useCandidatesView) =
            inputDeviceManager.evaluateOnStartInputView(attribute, this)
        if (useVirtualKeyboard) {
            val view = inputView
            if (view != null) {
                view.startInput(attribute, restarting)
            } else {
                // The deferred view is still missing; keep the state so it can be
                // replayed (including the layout the editor asks for) once it exists.
                pendingEditorInfo = attribute
            }
        }
        if (useCandidatesView) {
            if (currentInputConnection?.monitorCursorAnchor() != true) {
                if (!decorLocationUpdated) {
                    updateDecorLocation()
                }
                // anchor CandidatesView to bottom-left corner in case InputConnection does not
                // support monitoring CursorAnchorInfo
                candidatesView?.updateCursorAnchor(contentSize)
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        Timber.d("onFinishInputView: finishingInput=$finishingInput")
        decorLocationUpdated = false
        inputView?.onInputViewHidden()
        inputView?.dismissCandidateActionMenu()
        candidatesView?.dismissCandidateActionMenu()
        inputDeviceManager.onFinishInputView()
        // 彤管：收键盘时把攒着的字数报上去（不等攒满 200）
        runCatching { com.osfans.trime.util.YushuStats.flush(this) }
        // 按帧合并的坑：离开输入框前把攒下的组合文本落地，
        // 否则这最后一下按键会丢字。
        flushComposingNow()
        currentInputConnection?.apply {
            finishComposingText()
            monitorCursorAnchor(false)
        }
        composingText = ""
        postRimeJob {
            clearComposition()
        }
        InputFeedbackManager.finishInput()
    }

    private companion object {
        const val PHRASE_DEPLOY_COOLDOWN = 5 * 60 * 1000L

        /** 彤管：清空输入框时单次 deleteSurroundingText 的删除长度上限 */
        const val CHUNK = 512
    }

    // ---- 彤管：删除撤销栈（长按退格下滑 = 撤销刚删掉的内容）----
    private val undoDeleted = ArrayDeque<String>()
    private var undoRecording = true

    /**
     * 关掉「退格前读光标前一个字符」这个动作。
     *
     * 2026-12-12：芃羽说退格卡得受不了，提出去掉这个回退功能。
     * 这个读操作是退格路径上唯一的额外跨进程 IPC，去掉它之后退格只剩真正删字那一次。
     * 代价：「长按退格下滑撤销」没有内容可还原。
     */
    private val undoDeleteDisabled = true

    /**
     * 一轮连续退格已经开始。
     * 用来跳过「查光标前一个字符」那次跨进程 IPC —— 见 captureDeletedCharBeforeCursor。
     * 任何正常上屏（commitText）都会把它清掉，表示这一轮退格结束。
     */
    @Volatile
    private var deletingRun = false

    /** 彤管：记住一段被删掉的文字，供撤销使用。 */
    fun rememberDeleted(text: String) {
        if (!undoRecording || text.isEmpty()) return
        undoDeleted.addLast(text)
        var total = undoDeleted.sumOf { it.length }
        // 至少保留最近一条（清空输入框可能是一整段长文本）
        while ((undoDeleted.size > 300 || total > 6000) && undoDeleted.size > 1) {
            total -= undoDeleted.removeFirst().length
        }
    }

    /**
     * 彤管：在真正发出退格之前，抓光标前一个字符存进撤销栈。
     * 有编码时不记录——那时删掉的是 Rime 的编码，不是正文。
     *
     * 2026-12-12 晚：**整个关掉**（芃羽要求）。
     *
     * 前因：这里原来每次退格都调 ic.getTextBeforeCursor(2, 0) —— 跨进程同步 IPC。
     * 后来改成「一轮连续退格只查第一次」，他说还是卡，提出干脆去掉这个回退功能。
     *
     * 关掉之后退格路径上就**一次 IPC 都不剩**了（只剩真正删字的 deleteSurroundingText）。
     * 代价：「长按退格下滑撤销」这个手势不再有内容可还原，等于停用。
     * 想恢复就把下面这行的 return 删掉。
     */
    fun captureDeletedCharBeforeCursor() {
        if (undoDeleteDisabled) return
        val __bsT0 = System.nanoTime()
        val ic = currentInputConnection ?: return
        if (rime.run { statusCached }.isComposing) return
        // 按帧合并：读光标前内容前先落地，否则读到的是还没写进去的旧状态
        flushComposingNow()
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: return
        if (before.isEmpty()) return
        val last = before.last()
        // emoji 等代理对成对记录，避免撤销时插出半个字符
        val text = if (Character.isLowSurrogate(last) && before.length >= 2) before.takeLast(2) else last.toString()
        rememberDeleted(text)
        deletingRun = true
        com.osfans.trime.util.PerfTrace.mark(
            "backspace-getTextBeforeCursor",
            (System.nanoTime() - __bsT0) / 1_000_000,
        )
    }

    /** 彤管：撤销最近一次删除，成功返回 true。 */
    fun undoLastDelete(): Boolean {
        val text = undoDeleted.removeLastOrNull() ?: return false
        undoRecording = false
        try {
            commitText(text)
        } finally {
            undoRecording = true
        }
        return true
    }

    private fun clearUndoStack() {
        undoDeleted.clear()
    }

    fun commitText(text: String) {
        // 2026-12-11：每键耗时埋点（排查「App 内 WebView 输入卡」）
        val __perfT0 = System.nanoTime()
        // 彤管：用户开始输入新内容，之前的删除不可再撤销（避免插到新内容中间）
        if (undoRecording) clearUndoStack()
        // 按帧合并的坑：上屏前必须先把攒下的组合文本写进去，
        // 否则会出现「组合文字晚于上屏内容」的乱序。
        flushComposingNow()
        val ic = currentInputConnection ?: return

        // when composing text equals commit content, finish composing text as-is
        if (composingText.isNotEmpty() && composingText == text) {
            ic.finishComposingText()
        } else {
            ic.commitText(text, 1)
        }
        lastCommittedText = text
        composingText = ""
        deletingRun = false
        InputFeedbackManager.textCommitSpeak(text)

        // 彤管：学习「上一个词 -> 这个词」，并给出下一个词的候选
        PredictionStore.observe(text)
        val predicted = PredictionStore.predict(3)
        Timber.d("yushu-predict: commit=\"$text\" -> $predicted")
        inputView?.inputBar?.showPredictions(predicted)

        // 彤管：记住常用号码（手机号/身份证/银行卡），验证码这类短数字不记
        if (NumberMemory.classify(text) != null) {
            Thread {
                if (NumberMemory.remember(text)) mainHandler.post { schedulePhraseDeploy() }
            }.start()
        }

        // 彤管：输入字数统计（每日冲榜）。只数字，不记内容；攒够 200 字才发一次网络请求。
        // 用 runCatching 包住：统计坏了也绝不能影响上屏。
        runCatching { com.osfans.trime.util.YushuStats.add(this, text) }

        com.osfans.trime.util.PerfTrace.mark("commitText", (System.nanoTime() - __perfT0) / 1_000_000)
    }

    /** 彤管：开始输入新内容时收起「下一个词」预测 */
    fun clearPrediction() {
        inputView?.inputBar?.clearPredictions()
    }

    /**
     * 彤管：把语音/手写说过的**短词**记进 Rime 自定义短语，让它下次成为候选。
     *
     * 为什么：键盘走引擎，选词时引擎自己学；语音手写直接 commitText，不经过引擎，
     * 所以说过的话永远进不了词库。这里补上。
     * 只收 2~6 个纯汉字（整句不记），上限见 [com.osfans.trime.voice.PhraseMemory]。
     */
    fun learnPhraseFromInput(text: String) {
        if (!com.osfans.trime.voice.PhraseMemory.worthLearning(text)) return
        Thread {
            if (com.osfans.trime.voice.PhraseMemory.learn(text)) {
                mainHandler.post { schedulePhraseDeploy() }
            }
        }.start()
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastDeployAt = 0L

    /**
     * 词库里新增了号码，延迟几秒做一次部署让它生效。
     * 5 分钟内不重复部署，避免连续输入时反复重建词库。
     */
    private fun schedulePhraseDeploy() {
        val now = System.currentTimeMillis()
        val wait = maxOf(6000L, lastDeployAt + PHRASE_DEPLOY_COOLDOWN - now)
        mainHandler.removeCallbacks(phraseDeployRunnable)
        mainHandler.postDelayed(phraseDeployRunnable, wait)
    }

    private val phraseDeployRunnable =
        Runnable {
            val now = System.currentTimeMillis()
            if (now - lastDeployAt < PHRASE_DEPLOY_COOLDOWN) {
                schedulePhraseDeploy()
                return@Runnable
            }
            lastDeployAt = now
            postRimeJob { deploy() }
        }

    /**
     * 长按空格：不弹任何全屏层，键盘区域（board）替换成「语音页」。
     * 语音页出现的同一刻开始录音，松手即结束并上屏。
     */
    fun startVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            android.widget.Toast
                .makeText(this, "请先打开「同文输入法」App，授予麦克风权限", android.widget.Toast.LENGTH_LONG)
                .show()
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        inputView?.openVoiceWindow()
    }

    /**
     * 彤管：手写输入。键盘区域（board）替换成手写画板，
     * 写完一个字出候选条，点候选上屏后回到键盘。
     */
    fun openHandwritingWindow() {
        inputView?.openHandwritingWindow()
    }

    /**
     * 彤管：数字键盘「计算」键。抓取光标前末尾连续的算式，弹面板显示算式与结果，
     * 点「上屏」才把 "expr=结果" 写进输入框。抓取会自动剔除首尾的逗号、等号与空格。
     */
    fun openCalcWindow() {
        val ic = currentInputConnection ?: return
        val et =
            runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
                ?: run {
                    android.widget.Toast
                        .makeText(this, "光标前没有算式", android.widget.Toast.LENGTH_SHORT)
                        .show()
                    return
                }
        val full = et.text ?: return
        val sel = et.selectionStart.coerceAtMost(full.length)
        // 取光标前整段文本
        val before = full.subSequence(0, sel).toString()
        // 末尾连续的算式：允许数字、运算符、括号、小数点、空格、等号
        val m =
            Regex("""[0-9.+\-*/%()×÷= \uFF08\uFF09\uFF0B\uFF0D\uFF0E，]+$""")
                .find(before)
        val raw = m?.value ?: run {
            android.widget.Toast
                .makeText(this, "光标前没有算式", android.widget.Toast.LENGTH_SHORT)
                .show()
            return
        }
        // 从左找到第一个「数字/括号/正负号/小数点」作为算式真正起点，右侧去掉结尾的 =、空格、逗号
        val trimmedStart = raw.indexOfFirst { it.isDigit() || it == '(' || it == '-' || it == '+' || it == '.' }
        val exprRaw = if (trimmedStart >= 0) raw.substring(trimmedStart) else raw
        val rearTrimmed = exprRaw.trimEnd('=', ' ', '，', ',')
        // 至少要有一个运算符且至少一个数字，否则不算算式
        if (!rearTrimmed.any { it.isDigit() } || !rearTrimmed.any { "+-*/%×÷".contains(it) }) {
            android.widget.Toast
                .makeText(this, "光标前没有算式", android.widget.Toast.LENGTH_SHORT)
                .show()
            return
        }
        val exprStart = m.range.first + trimmedStart.coerceAtLeast(0)
        val exprEnd = exprStart + rearTrimmed.length
        inputView?.openCalcWindow(rearTrimmed, exprStart, exprEnd)
    }

    /**
     * 彤管：长按退格 -> 清空当前输入框。
     * 优先用 deleteSurroundingText 一次性删掉光标前后全部文字；
     * 部分输入框对单次删除长度有限制，就分块删，直到文本清空或达到上限。
     */
    fun clearInputBox() {
        val ic = currentInputConnection ?: return
        runCatching {
            val et = ic.getExtractedText(ExtractedTextRequest(), 0)
            val len = et?.text?.length ?: 0
            if (len <= 0) return@runCatching
            // 彤管：清屏前把全文存进撤销栈，下滑仍可恢复
            et?.text?.toString()?.let { rememberDeleted(it) }
            val sel = (et?.selectionStart ?: 0).coerceIn(0, len)
            ic.beginBatchEdit()
            var before = sel
            var after = len - sel
            var guard = 0
            while ((before > 0 || after > 0) && guard++ < 64) {
                val b = before.coerceAtMost(CHUNK)
                val a = after.coerceAtMost(CHUNK)
                ic.deleteSurroundingText(b, a)
                before -= b
                after -= a
            }
            ic.endBatchEdit()
            android.widget.Toast
                .makeText(this, "已清空输入框", android.widget.Toast.LENGTH_SHORT)
                .show()
        }
    }

    /**
     * Constructs a meta state integer flag which can be used for setting the `metaState` field when sending a KeyEvent
     * to the input connection. If this method is called without a meta modifier set to true, the default value `0` is
     * returned.
     *
     * @param ctrl Set to true to enable the CTRL meta modifier. Defaults to false.
     * @param alt Set to true to enable the ALT meta modifier. Defaults to false.
     * @param shift Set to true to enable the SHIFT meta modifier. Defaults to false.
     *
     * @return An integer containing all meta flags passed and formatted for use in a [KeyEvent].
     */
    fun meta(
        alt: Boolean = false,
        ctrl: Boolean = false,
        shift: Boolean = false,
        meta: Boolean = false,
        sym: Boolean = false,
    ): Int {
        var metaState = 0
        if (alt) metaState = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (ctrl) metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (shift) metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (meta) metaState = metaState or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        if (sym) metaState = metaState or KeyEvent.META_SYM_ON
        return metaState
    }

    private fun sendDownKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        flushComposingNow() // 按帧合并：发按键前先落地
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    private fun sendUpKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        flushComposingNow() // 按帧合并：发按键前先落地
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    /**
     * Same as [InputMethodService.sendDownUpKeyEvents] but also allows to set meta state.
     *
     * @param keyEventCode The key code to send, use a key code defined in Android's [KeyEvent].
     * @param metaState Flags indicating which meta keys are currently pressed.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun sendDownUpKeyEvent(
        keyEventCode: Int,
        metaState: Int = meta(),
    ): Boolean {
        val eventTime = SystemClock.uptimeMillis()
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT)
        }
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SYM)
        }
        sendDownKeyEvent(eventTime, keyEventCode, metaState)
        sendUpKeyEvent(eventTime, keyEventCode, metaState)
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SYM)
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT)
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        }
        return true
    }

    private fun forwardKeyEvent(event: KeyEvent): Boolean {
        val keyVal = KeyValue.fromKeyEvent(event)
        if (keyVal.value != RimeKeyMapping.RimeKey_VoidSymbol) {
            val modifiers = KeyModifiers.fromKeyEvent(event)
            postRimeJob {
                processKey(keyVal, modifiers, isVirtual = false)
            }
            return true
        }
        Timber.d("Skipped KeyEvent: $event")
        return false
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        if (inputDeviceManager.evaluateOnKeyDown(event, this)) {
            decorLocationUpdated = false
            forceShowSelf()
        }
        return forwardKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean = forwardKeyEvent(event) || super.onKeyUp(keyCode, event)

    // Added in API level 14, deprecated in 29
    // it's needed because editors still use it even on API 36
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        inputDeviceManager.evaluateOnViewClicked(this)
    }

    @RequiresApi(34)
    override fun onUpdateEditorToolType(toolType: Int) {
        super.onUpdateEditorToolType(toolType)
        inputDeviceManager.evaluateOnUpdateEditorToolType(toolType, this)
    }

    fun switchToPrevIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToPreviousInputMethod()
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToLastInputMethod(window.window!!.attributes.token)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the previous IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun switchToNextIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToNextInputMethod(false)
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToNextInputMethod(window.window!!.attributes.token, false)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the next IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun shareText(): Boolean {
        val ic = currentInputConnection ?: return false
        val cs = ic.getSelectedText(0)
        if (cs == null) ic.performContextMenuAction(android.R.id.selectAll)
        return ic.performContextMenuAction(android.R.id.shareText)
    }

    /** 編輯操作 */
    fun hookKeyboard(
        code: Int,
        mask: Int,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        // 没按下 Ctrl 键
        if (mask != KeyEvent.META_CTRL_ON) {
            return false
        }

        if (prefs.keyboard.hookCtrlZY.getValue()) {
            when (code) {
                KeyEvent.KEYCODE_Y -> return ic.performContextMenuAction(android.R.id.redo)
                KeyEvent.KEYCODE_Z -> return ic.performContextMenuAction(android.R.id.undo)
            }
        }

        when (code) {
            KeyEvent.KEYCODE_A -> {
                // 全选
                return if (prefs.keyboard.hookCtrlA.getValue()) {
                    ic.performContextMenuAction(android.R.id.selectAll)
                } else {
                    false
                }
            }

            KeyEvent.KEYCODE_X -> {
                // 剪切
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) return ic.performContextMenuAction(android.R.id.cut)
                    }
                }
                Timber.w("hookKeyboard cut fail")
                return false
            }

            KeyEvent.KEYCODE_C -> {
                // 复制
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) {
                            ic.performContextMenuAction(android.R.id.copy).also { result ->
                                if (result) {
                                    clearTextSelection()
                                }
                                return result
                            }
                        }
                    }
                }
                Timber.w("hookKeyboard copy fail")
                return false
            }

            KeyEvent.KEYCODE_V -> {
                // 粘贴
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et == null) {
                        Timber.d("hookKeyboard paste, et == null, try commitText")
                        val clipboardText = clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)
                        if (ic.commitText(clipboardText, 1)) {
                            return true
                        }
                    } else if (ic.performContextMenuAction(android.R.id.paste)) {
                        return true
                    }
                    Timber.w("hookKeyboard paste fail")
                }
                return false
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        val moveTo = et.text.findSectionFrom(et.startOffset + et.selectionEnd)
                        ic.setSelection(moveTo, moveTo)
                        return true
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT ->
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        val moveTo = et.text.findSectionFrom(et.startOffset + et.selectionStart, true)
                        ic.setSelection(moveTo, moveTo)
                        return true
                    }
                }
        }
        return false
    }

    fun clearTextSelection() {
        val ic = currentInputConnection ?: return
        val etr = ExtractedTextRequest().apply { token = 0 }
        val et = currentInputConnection.getExtractedText(etr, 0)
        et?.let {
            if (it.selectionStart != it.selectionEnd) {
                ic.setSelection(it.selectionEnd, it.selectionEnd)
            }
        }
    }

    /** Returns false when there is no editor to write to, so a caller can retry later. */
    internal fun updateComposingText(text: String): Boolean {
        if (currentInputConnection == null) return false
        // 2026-12-11 彤管优化（第三轮：按帧合并，专治 App 内 WebView 卡顿）
        //
        // 前两轮已经把每键的 IPC 从 4 次降到 1 次，但 WebView 里还是卡。
        // 原因：WebView 的 InputConnection 跨进程到 Chromium 渲染器，**每次调用都是同步等待**，
        // 而 Chrome 自己有 IME 事件合批优化，所以同一个网页在 Chrome 里不卡、在 App 内 WebView 里卡。
        //
        // 这一轮把 setComposingText 也合批：按键只记录最新文本，
        // 用 postOnAnimation 在下一帧统一提交一次。同一帧内连按多次 → 只提交最后一次，
        // 连续输入的 IPC 次数减少一半以上。代价是最多 16ms 延迟，人感知不到。
        pendingComposing = text
        if (!composingScheduled) {
            composingScheduled = true
            // InputMethodService 没有 Activity 的 window.decorView，
            // 挂到输入法自己的视图上（拿不到就退化为直接提交，绝不丢字）。
            val anchor: android.view.View? = inputView ?: candidatesView
            if (anchor != null) {
                anchor.postOnAnimation { flushComposing() }
            } else {
                composingScheduled = false
                flushComposing()
            }
        }
        return true
    }

    /** 待提交的组合文本（按帧合并用） */
    private var pendingComposing: String? = null
    private var composingScheduled = false

    /** 把攒下的组合文本真正写进 InputConnection。主线程调用。 */
    private fun flushComposing() {
        val __perfT0 = System.nanoTime()
        composingScheduled = false
        val text = pendingComposing ?: return
        pendingComposing = null
        val ic = currentInputConnection ?: return
        if (text == composingText) return // 这一帧没变化，不碰 InputConnection

        if (composingText.isNotEmpty() || text.isNotEmpty()) {
            if (composingText.isEmpty() && text.isNotEmpty() && hasSelection) {
                // 有选中文本时，第一次组合要先删掉它，否则会插在选中内容前面。
                ic.deleteSurroundingText(1, 0)
                hasSelection = false
            }
            ic.setComposingText(text, 1)
            if (text.isEmpty()) {
                ic.finishComposingText()
            }
        }
        composingText = text
        com.osfans.trime.util.PerfTrace.mark("setComposingText", (System.nanoTime() - __perfT0) / 1_000_000)
    }

    /**
     * 立刻把待提交的组合文本落地。
     * 上屏（commitText）、丢焦点、切换输入框之前必须先调这个，
     * 否则合批里的内容还没写进去，顺序就乱了。
     */
    private fun flushComposingNow() {
        if (composingScheduled || pendingComposing != null) {
            flushComposing()
        }
    }

    /** 由 onUpdateSelection 维护：当前是否有选中文本。避免每键去问 InputConnection。 */
    @Volatile
    private var hasSelection: Boolean = false

    fun getActiveText(type: Int): String {
        val rimeComposition = rime.run { compositionCached }
        val selected = currentInputConnection?.getSelectedText(0)?.toString()
        val commitPreview = rimeComposition.commitTextPreview
        val preedit = rimeComposition.preedit ?: ""
        val beforeCursor = getTextAroundCursor(1024, before = true) ?: ""
        val afterCursor = getTextAroundCursor(before = false) ?: ""
        val lastCommitted = lastCommittedText

        return sequenceOf(
            when (type) {
                2 -> preedit
                3 -> selected
                4 -> beforeCursor
                1 -> lastCommitted
                else -> null
            },
            commitPreview,
            selected,
            lastCommitted,
            beforeCursor,
            afterCursor,
        )
            .firstOrNull { it?.isNotEmpty() == true } ?: ""
    }

    private fun getTextAroundCursor(
        initialStep: Int = 1024,
        before: Boolean,
    ): String? {
        val ic = currentInputConnection ?: return null
        var step = initialStep
        while (true) {
            val text = (if (before) ic.getTextBeforeCursor(step, 0) else ic.getTextAfterCursor(step, 0)) ?: return ""
            if (text.length < step) return text.toString()
            step *= 2
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private var showingDialog: Dialog? = null

    fun showDialog(dialog: Dialog) {
        showingDialog?.dismiss()
        dialog.window?.also {
            it.attributes.apply {
                token = decorView.windowToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            it.addFlags(
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            )
            it.setDimAmount(styledFloat(android.R.attr.backgroundDimAmount))
        }
        dialog.setOnDismissListener {
            showingDialog = null
        }
        dialog.show()
        showingDialog = dialog
    }
}

/**
 * A virtual Return carrying shift, control, alt, or meta is a key chord and is
 * forwarded with the modifier keys. Caps Lock or Num Lock alone is not.
 */
internal fun KeyModifiers.isReturnChord(): Boolean = shift || ctrl || alt || meta
