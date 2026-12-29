package com.axionqs.bento.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * Modern floating in-shade dialogs matching Bluetooth's rounded Material 3 card style:
 *  - Torch Intensity popup dialog (live slider + 25/50/75/100% presets + ON/OFF switch)
 *  - Dedicated Wi-Fi-only popup dialog (connected SSID + nearby networks + ON/OFF switch, NO mobile data clutter)
 */
object SystemUiDialogs {

    private var activeDialogRef: WeakReference<Dialog>? = null
    private var activeCleanup: (() -> Unit)? = null

    fun dismissActive() {
        runCatching { activeCleanup?.invoke() }
        activeCleanup = null
        runCatching { activeDialogRef?.get()?.dismiss() }
        activeDialogRef = null
    }

    private fun buildDialogShell(context: Context): Dialog {
        return Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.50f)
                val dm = context.resources.displayMetrics
                val d = dm.density
                val isLandscape = dm.widthPixels > dm.heightPixels
                val maxW = ((if (isLandscape) 600f else 420f) * d).roundToInt()
                val w = (dm.widthPixels * if (isLandscape) 0.72f else 0.90f).roundToInt().coerceAtMost(maxW)
                setLayout(w, WindowManager.LayoutParams.WRAP_CONTENT)
            }
        }
    }

    private fun showDialogSafely(
        context: Context,
        cardBuilder: (Dialog) -> View,
        onShown: (Dialog) -> Unit = {},
        onCleanup: () -> Unit = {}
    ): Dialog? {
        dismissActive()
        val candidates = intArrayOf(
            2009, // TYPE_KEYGUARD_DIALOG (floats over shade & lockscreen inside SystemUI)
            2020, // TYPE_VOLUME_OVERLAY
            2008, // TYPE_SYSTEM_DIALOG
            2038  // TYPE_APPLICATION_OVERLAY
        )
        for (t in candidates) {
            val dialog = buildDialogShell(context)
            var cleaned = false
            val cleanupOnce = {
                if (!cleaned) {
                    cleaned = true
                    runCatching { onCleanup() }
                    if (activeDialogRef?.get() === dialog) {
                        activeDialogRef = null
                        activeCleanup = null
                    }
                }
            }
            dialog.setOnDismissListener { cleanupOnce() }
            val ok = runCatching {
                dialog.setContentView(cardBuilder(dialog))
                dialog.window?.setType(t)
                dialog.show()
                true
            }.getOrDefault(false)
            if (ok) {
                activeDialogRef = WeakReference(dialog)
                activeCleanup = cleanupOnce
                runCatching { onShown(dialog) }
                return dialog
            } else {
                cleanupOnce()
            }
        }
        return null
    }

    fun showTorchIntensityDialog(
        context: Context,
        cameraManager: CameraManager?,
        torchCameraId: String?,
        flashlightController: Any?,
        initialOn: Boolean,
        accentColor: Int = Color.parseColor("#B7DEFA"),
        hapticsEnabled: Boolean = true,
        onStateChanged: (Boolean) -> Unit = {}
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val cm = cameraManager
        val camId = torchCameraId
        var isOn = initialOn

        val maxLevel = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cm != null && camId != null) {
                cm.getCameraCharacteristics(camId).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
            } else 1
        }.getOrDefault(1)

        var currentLevel = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cm != null && camId != null && maxLevel > 1) {
                cm.getTorchStrengthLevel(camId).coerceIn(1, maxLevel)
            } else maxLevel.coerceAtLeast(1)
        }.getOrDefault(maxLevel.coerceAtLeast(1))

        fun applyTorch(on: Boolean, level: Int) {
            isOn = on
            currentLevel = level.coerceIn(1, maxLevel.coerceAtLeast(1))
            var handled = false
            if (on && maxLevel > 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cm != null && camId != null) {
                handled = runCatching {
                    cm.turnOnTorchWithStrengthLevel(camId, currentLevel)
                    true
                }.getOrDefault(false)
            }
            if (!handled && flashlightController != null) {
                handled = runCatching {
                    val m = flashlightController.javaClass.methods.firstOrNull {
                        it.name == "setFlashlight" && it.parameterCount == 1
                    } ?: return@runCatching false
                    m.invoke(flashlightController, on)
                    true
                }.getOrDefault(false)
            }
            if (!handled && cm != null && camId != null) {
                runCatching { cm.setTorchMode(camId, on) }
            }
            onStateChanged(on)
        }

        val dark = com.axionqs.bento.config.QsConfig.isDarkUi(context)
        val cardBg = Color.parseColor(if (dark) "#F5172228" else "#F7F4F8FB")
        val cardStroke = Color.parseColor(if (dark) "#2B414D" else "#C6D4DF")
        val fgColor = Color.parseColor(if (dark) "#F2F7FA" else "#111C22")
        val subColor = Color.parseColor(if (dark) "#9FB4BF" else "#4C626E")
        val chipBg = Color.parseColor(if (dark) "#22333D" else "#E0EAF1")
        val inactiveBadgeBg = Color.parseColor(if (dark) "#253640" else "#DCE6EE")
        val activeInk = if (com.axionqs.bento.config.QsConfig.isLightColor(accentColor)) Color.parseColor("#0E1A22") else Color.WHITE

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dpF(28)
                        setStroke(dp(1), cardStroke)
                    }
                    setPadding(dp(20), dp(18), dp(20), dp(16))
                }

                // Header
                val head = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val iconBadge = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        setColor(if (isOn) accentColor else inactiveBadgeBg)
                        cornerRadius = 999f
                    }
                }
                val iconView = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(
                        context,
                        BentoIcon.FLASHLIGHT,
                        if (isOn) activeInk else fgColor
                    ).apply {
                        cutoutColor = if (isOn) accentColor else inactiveBadgeBg
                    })
                }
                iconBadge.addView(iconView, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                head.addView(iconBadge, LinearLayout.LayoutParams(dp(44), dp(44)))

                val titleCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                }
                titleCol.addView(TextView(context).apply {
                    text = "Torch"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                })
                val pct = if (maxLevel > 1) "${((currentLevel / maxLevel.toFloat()) * 100f).roundToInt()}%" else if (isOn) "On" else "Off"
                val subTv = TextView(context).apply {
                    text = if (maxLevel > 1) "Brightness · $pct" else "Status · $pct"
                    setTextColor(subColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
                titleCol.addView(subTv)
                head.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                val presetChips = mutableListOf<Pair<Int, Button>>()
                fun syncUi() {
                    val badgeBg = if (isOn) accentColor else inactiveBadgeBg
                    iconBadge.background = GradientDrawable().apply {
                        setColor(badgeBg)
                        cornerRadius = 999f
                    }
                    iconView.setImageDrawable(BentoIconDrawable.forContext(
                        context,
                        BentoIcon.FLASHLIGHT,
                        if (isOn) activeInk else fgColor
                    ).apply { cutoutColor = badgeBg })
                    val p = if (maxLevel > 1) "${((currentLevel / maxLevel.toFloat()) * 100f).roundToInt()}%" else if (isOn) "On" else "Off"
                    subTv.text = if (maxLevel > 1) {
                        if (isOn) "Brightness · $p" else "Off · Ready ($p)"
                    } else {
                        if (isOn) "On" else "Off"
                    }
                    presetChips.forEach { (lv, btn) ->
                        val active = isOn && currentLevel == lv
                        btn.background = GradientDrawable().apply {
                            setColor(if (active) accentColor else chipBg)
                            cornerRadius = dpF(999)
                        }
                        btn.setTextColor(if (active) activeInk else fgColor)
                    }
                }

                var suppressSwitch = false
                val sw = Switch(context).apply {
                    isChecked = isOn
                    setOnCheckedChangeListener { _, checked ->
                        if (suppressSwitch) return@setOnCheckedChangeListener
                        if (hapticsEnabled) BentoMotion.performHaptic(this, if (checked) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TOGGLE_OFF)
                        applyTorch(checked, currentLevel)
                        syncUi()
                    }
                }
                fun setSwitchCheckedSilent(checked: Boolean) {
                    if (sw.isChecked != checked) {
                        suppressSwitch = true
                        sw.isChecked = checked
                        suppressSwitch = false
                    }
                }

                head.addView(sw)
                card.addView(head)

                if (maxLevel > 1) {
                    var lastHapticLv = currentLevel
                    val seek = SeekBar(context).apply {
                        max = maxLevel - 1
                        progress = (currentLevel - 1).coerceIn(0, maxLevel - 1)
                        setPadding(dp(4), dp(18), dp(4), dp(10))
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                val lv = p + 1
                                currentLevel = lv
                                if (fromUser) {
                                    applyTorch(true, lv)
                                    setSwitchCheckedSilent(true)
                                    syncUi()
                                    if (hapticsEnabled && lv != lastHapticLv) {
                                        lastHapticLv = lv
                                        BentoMotion.performHaptic(this@apply, BentoMotion.HapticKind.TICK)
                                    }
                                }
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) {}
                        })
                    }
                    card.addView(seek)

                    // Quick preset chips: 25% | 50% | 75% | 100%
                    val presetsRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(2), 0, dp(14))
                    }
                    listOf(25, 50, 75, 100).forEachIndexed { idx, p ->
                        val targetLv = ((p / 100f) * maxLevel).roundToInt().coerceIn(1, maxLevel)
                        val chip = makePill(context, "$p%", chipBg, fgColor, dpF(999), hapticsEnabled) {
                            if (hapticsEnabled) BentoMotion.performHaptic(it, BentoMotion.HapticKind.TAP)
                            seek.progress = (targetLv - 1).coerceIn(0, maxLevel - 1)
                            applyTorch(true, targetLv)
                            setSwitchCheckedSilent(true)
                            syncUi()
                        }
                        presetChips.add(targetLv to chip)
                        presetsRow.addView(chip, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx < 3) marginEnd = dp(6)
                        })
                    }
                    card.addView(presetsRow)
                } else {
                    card.addView(TextView(context).apply {
                        text = "Hardware camera HAL reports fixed single-level brightness on this device. Use the switch above to toggle Torch."
                        setTextColor(subColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, dp(14), 0, dp(14))
                    })
                }

                syncUi()

                // Done button
                val footer = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }
                footer.addView(makePill(context, "Done", accentColor, activeInk, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
                card.addView(footer)
                card
            }
        )
    }

    fun showWifiFloatingDialog(
        context: Context,
        wifiManager: WifiManager?,
        accentColor: Int = Color.parseColor("#B7DEFA"),
        hapticsEnabled: Boolean = true,
        onOpenWifiSettings: () -> Unit,
        onStateChanged: () -> Unit = {}
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val wm = wifiManager
        var wifiReceiver: android.content.BroadcastReceiver? = null
        var refreshUiFn: (() -> Unit)? = null

        fun readConnectedSsid(): String? {
            if (wm?.isWifiEnabled != true) return null
            return runCatching {
                @Suppress("DEPRECATION")
                val raw = wm.connectionInfo?.ssid?.replace("\"", "")
                if (raw.isNullOrBlank() || raw == "<unknown ssid>") null else raw
            }.getOrNull()
        }

        fun readConnectedDetails(): String {
            if (wm?.isWifiEnabled != true) return "Off"
            return runCatching {
                @Suppress("DEPRECATION")
                val info = wm.connectionInfo ?: return@runCatching "On"
                val ssid = info.ssid?.replace("\"", "")
                if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") return@runCatching "Disconnected"
                val freq = if (info.frequency >= 4900) "5 GHz" else if (info.frequency > 2000) "2.4 GHz" else ""
                val spd = if (info.linkSpeed > 0) "${info.linkSpeed} Mbps" else ""
                listOf("Connected", freq, spd).filter { it.isNotEmpty() }.joinToString(" · ")
            }.getOrDefault("On")
        }

        val dark = com.axionqs.bento.config.QsConfig.isDarkUi(context)
        val dm = context.resources.displayMetrics
        val listMaxH = if (dm.widthPixels > dm.heightPixels) {
            (dm.heightPixels * 0.36f).roundToInt().coerceIn(dp(110), dp(170))
        } else dp(235)
        val cardBg = Color.parseColor(if (dark) "#F5172228" else "#F7F4F8FB")
        val cardStroke = Color.parseColor(if (dark) "#2B414D" else "#C6D4DF")
        val fgColor = Color.parseColor(if (dark) "#F2F7FA" else "#111C22")
        val subColor = Color.parseColor(if (dark) "#9FB4BF" else "#4C626E")
        val rowBg = Color.parseColor(if (dark) "#1E2C34" else "#E6EEF4")
        val chipBg = Color.parseColor(if (dark) "#22333D" else "#DDE7EF")
        val inactiveBadgeBg = Color.parseColor(if (dark) "#253640" else "#DCE6EE")
        val activeInk = if (com.axionqs.bento.config.QsConfig.isLightColor(accentColor)) Color.parseColor("#0E1A22") else Color.WHITE

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dpF(28)
                        setStroke(dp(1), cardStroke)
                    }
                    setPadding(dp(18), dp(18), dp(18), dp(14))
                }

                var enabled = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)

                // Header
                val head = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), 0, dp(2), dp(10))
                }
                val iconBadge = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        setColor(if (enabled) accentColor else inactiveBadgeBg)
                        cornerRadius = 999f
                    }
                }
                val iconView = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(
                        context, BentoIcon.WIFI,
                        if (enabled) activeInk else fgColor
                    ))
                }
                iconBadge.addView(iconView, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                head.addView(iconBadge, LinearLayout.LayoutParams(dp(44), dp(44)))

                val titleCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                }
                titleCol.addView(TextView(context).apply {
                    text = "Wi-Fi"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                })
                val statusTv = TextView(context).apply {
                    text = readConnectedDetails()
                    setTextColor(subColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                titleCol.addView(statusTv)
                head.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                val listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val scroll = ScrollView(context).apply {
                    isVerticalScrollBarEnabled = true
                }
                scroll.addView(listContainer)
                val scrollLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listMaxH).apply {
                    bottomMargin = dp(10)
                }

                fun populateNetworks() {
                    listContainer.removeAllViews()
                    if (!enabled) {
                        scrollLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        scroll.layoutParams = scrollLp
                        listContainer.addView(TextView(context).apply {
                            text = "Turn on Wi-Fi to see nearby networks"
                            setTextColor(subColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(dp(6), dp(14), dp(6), dp(14))
                            gravity = Gravity.CENTER
                        })
                        return
                    }

                    scrollLp.height = listMaxH
                    scroll.layoutParams = scrollLp

                    val curSsid = readConnectedSsid()
                    if (!curSsid.isNullOrBlank()) {
                        val activeRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = GradientDrawable().apply {
                                setColor(Color.argb(if (dark) 46 else 32, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                                cornerRadius = dpF(18)
                                setStroke(dp(1), Color.argb(if (dark) 95 else 110, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                            }
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            setOnClickListener {
                                dialog.dismiss()
                                onOpenWifiSettings()
                            }
                        }
                        activeRow.addView(ImageView(context).apply {
                            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.WIFI, accentColor))
                        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
                        val cols = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                        cols.addView(TextView(context).apply {
                            text = curSsid
                            setTextColor(fgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        cols.addView(TextView(context).apply {
                            text = readConnectedDetails()
                            setTextColor(accentColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        activeRow.addView(cols, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        listContainer.addView(activeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(8)
                        })
                    }

                    val scans: List<ScanResult> = runCatching {
                        @Suppress("DEPRECATION")
                        wm?.scanResults.orEmpty()
                            .filter {
                                @Suppress("DEPRECATION")
                                !it.SSID.isNullOrBlank() && it.SSID != curSsid
                            }
                            .sortedByDescending { it.level }
                            .distinctBy {
                                @Suppress("DEPRECATION")
                                it.SSID
                            }
                            .take(10)
                    }.getOrDefault(emptyList())

                    if (scans.isNotEmpty()) {
                        listContainer.addView(TextView(context).apply {
                            text = "Available networks"
                            setTextColor(subColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(dp(6), dp(2), dp(6), dp(6))
                        })
                    } else if (curSsid.isNullOrBlank()) {
                        listContainer.addView(TextView(context).apply {
                            text = "Scanning for Wi-Fi networks…"
                            setTextColor(subColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(dp(6), dp(14), dp(6), dp(14))
                            gravity = Gravity.CENTER
                        })
                    }

                    scans.forEach { sr ->
                        @Suppress("DEPRECATION")
                        val ssid = sr.SSID
                        val caps = sr.capabilities.orEmpty()
                        val secType = when {
                            caps.contains("SAE") -> "WPA3"
                            caps.contains("EAP") -> "Enterprise"
                            caps.contains("WPA") -> "Secured"
                            caps.contains("WEP") -> "WEP"
                            caps.contains("OWE") -> "Enhanced Open"
                            else -> "Open"
                        }
                        val sigLabel = when {
                            sr.level >= -60 -> "Strong"
                            sr.level >= -72 -> "Good"
                            else -> "Weak"
                        }
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = GradientDrawable().apply {
                                setColor(rowBg)
                                cornerRadius = dpF(16)
                            }
                            setPadding(dp(12), dp(9), dp(12), dp(9))
                            setOnClickListener {
                                if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                                val connectedSaved = tryConnectSavedNetwork(wm, ssid)
                                if (connectedSaved) {
                                    statusTv.text = "Connecting to $ssid…"
                                    postDelayed({
                                        if (!dialog.isShowing) return@postDelayed
                                        statusTv.text = readConnectedDetails()
                                        populateNetworks()
                                        onStateChanged()
                                    }, 1600L)
                                } else {
                                    dialog.dismiss()
                                    onOpenWifiSettings()
                                }
                            }
                        }
                        row.addView(ImageView(context).apply {
                            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.WIFI, fgColor))
                        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
                        val cols = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                        cols.addView(TextView(context).apply {
                            text = ssid
                            setTextColor(fgColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        cols.addView(TextView(context).apply {
                            text = "$sigLabel · $secType"
                            setTextColor(subColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                        })
                        row.addView(cols, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        listContainer.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(6)
                        })
                    }
                }

                val sw = Switch(context).apply {
                    isChecked = enabled
                    setOnCheckedChangeListener { _, checked ->
                        enabled = checked
                        if (hapticsEnabled) BentoMotion.performHaptic(this, if (checked) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TOGGLE_OFF)
                        runCatching {
                            @Suppress("DEPRECATION")
                            wm?.setWifiEnabled(checked)
                        }
                        iconBadge.background = GradientDrawable().apply {
                            setColor(if (checked) accentColor else inactiveBadgeBg)
                            cornerRadius = 999f
                        }
                        iconView.setImageDrawable(BentoIconDrawable.forContext(
                            context, BentoIcon.WIFI,
                            if (checked) activeInk else fgColor
                        ))
                        statusTv.text = if (checked) "Turning on…" else "Off"
                        populateNetworks()
                        onStateChanged()
                        postDelayed({
                            if (!dialog.isShowing) return@postDelayed
                            statusTv.text = readConnectedDetails()
                            if (checked) runCatching { @Suppress("DEPRECATION") wm?.startScan() }
                            populateNetworks()
                            onStateChanged()
                        }, 1200L)
                    }
                }
                head.addView(sw)
                card.addView(head)
                card.addView(scroll, scrollLp)

                // Footer buttons: See all / Settings + Done
                val footer = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                footer.addView(makePill(context, "See all", chipBg, fgColor, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOpenWifiSettings()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
                footer.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                footer.addView(makePill(context, "Done", accentColor, activeInk, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
                card.addView(footer)

                refreshUiFn = {
                    if (dialog.isShowing) {
                        enabled = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)
                        statusTv.text = readConnectedDetails()
                        populateNetworks()
                        onStateChanged()
                    }
                }

                if (enabled) runCatching { @Suppress("DEPRECATION") wm?.startScan() }
                populateNetworks()
                card
            },
            onShown = {
                val rec = object : android.content.BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: android.content.Intent?) {
                        refreshUiFn?.invoke()
                    }
                }
                wifiReceiver = rec
                runCatching {
                    val filter = android.content.IntentFilter().apply {
                        addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                        @Suppress("DEPRECATION")
                        addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
                        addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.applicationContext.registerReceiver(rec, filter, Context.RECEIVER_NOT_EXPORTED)
                    } else {
                        context.applicationContext.registerReceiver(rec, filter)
                    }
                }
            },
            onCleanup = {
                wifiReceiver?.let { rec ->
                    runCatching { context.applicationContext.unregisterReceiver(rec) }
                }
                wifiReceiver = null
                refreshUiFn = null
            }
        )
    }

    private fun tryConnectSavedNetwork(wm: WifiManager?, ssid: String): Boolean {
        wm ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            val configs = wm.configuredNetworks ?: return@runCatching false
            @Suppress("DEPRECATION")
            val match = configs.firstOrNull { it.SSID?.replace("\"", "") == ssid } ?: return@runCatching false
            val m = wm.javaClass.methods.firstOrNull { it.name == "connect" && it.parameterCount == 2 }
                ?: return@runCatching false
            m.invoke(wm, match.networkId, null)
            true
        }.getOrDefault(false)
    }

    /**
     * AxionOS 2.9 Expanded Media Player Popup:
     *   - FLAG_BLUR_BEHIND (radius 90px, dim 0.25f) when cross-window blur is enabled,
     *     falling back cleanly to dim 0.65f + solid card when blur is off.
     *   - Adaptive portrait (32dp radius, 420dp max) and landscape (28dp radius, 640dp max) layouts.
     *   - Large cover art, seek bar + timestamps, Prev / Play-Pause pill / Next,
     *     inline Media Volume slider, Output switcher, and Open App button.
     */
    fun showExpandedMediaDialog(
        context: Context,
        readMedia: () -> com.axionqs.bento.hook.MediaUiState,
        readVolume: () -> Float,
        onVolumeChange: (Float) -> Unit,
        onPrev: () -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onSeekTo: (Long) -> Unit,
        onOutput: () -> Unit,
        onOpenApp: () -> Unit,
        accentColor: Int = Color.parseColor("#B7DEFA"),
        activeIconColor: Int = Color.parseColor("#0E1A22"),
        trimLetterbox: Boolean = true,
        hapticsEnabled: Boolean = true
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var alive = false
        var lastArtGen = -1
        var lastArtSize = 0
        var lastDurationMs = 0L
        var isSeeking = false
        var isVolDragging = false
        var syncState: (() -> Unit)? = null

        val tick = object : Runnable {
            override fun run() {
                if (!alive) return
                runCatching { syncState?.invoke() }
                handler.postDelayed(this, 850L)
            }
        }

        val blurOn = com.axionqs.bento.config.QsConfig.isWindowBlurEnabled(context)
        val dm = context.resources.displayMetrics
        val isLandscape = dm.widthPixels > dm.heightPixels
        val dark = com.axionqs.bento.config.QsConfig.isDarkUi(context)
        val cardBg = if (blurOn) {
            Color.argb(168, if (dark) 18 else 238, if (dark) 26 else 242, if (dark) 31 else 246)
        } else {
            Color.parseColor(if (dark) "#F5172228" else "#F5EEF3F6")
        }
        val fgColor = Color.parseColor(if (dark) "#F2F7FA" else "#101A20")
        val subColor = Color.parseColor(if (dark) "#A3B8C2" else "#4C616B")
        val chipBg = Color.argb(if (dark) 42 else 28, if (dark) 255 else 0, if (dark) 255 else 0, if (dark) 255 else 0)

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val root = LinearLayout(context).apply {
                    orientation = if (isLandscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                    gravity = if (isLandscape) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dpF(if (isLandscape) 28 else 32)
                        setStroke(dp(1), Color.argb(if (dark) 45 else 30, 255, 255, 255))
                    }
                    setPadding(dp(20), dp(18), dp(20), dp(18))
                }

                val artSz = if (isLandscape) {
                    (minOf(dm.heightPixels - dp(120), (dm.widthPixels * 0.30f).roundToInt())).coerceIn(dp(116), dp(200))
                } else {
                    (minOf(dm.widthPixels - dp(96), (dm.heightPixels * 0.34f).roundToInt())).coerceIn(dp(160), dp(280))
                }
                val artView = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply {
                        setColor(chipBg)
                        cornerRadius = dpF(if (isLandscape) 20 else 24)
                    }
                    clipToOutline = true
                }

                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }

                // Header bar (title + Output + Open App)
                val headRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                headRow.addView(TextView(context).apply {
                    text = "Media player"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                headRow.addView(makePill(context, "Output", chipBg, fgColor, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOutput()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) })
                headRow.addView(makePill(context, "Open", accentColor, activeIconColor, dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOpenApp()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)))

                if (isLandscape) {
                    root.addView(artView, LinearLayout.LayoutParams(artSz, artSz).apply { marginEnd = dp(20) })
                    infoCol.addView(headRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                } else {
                    root.addView(headRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
                    val artWrap = FrameLayout(context)
                    artWrap.addView(artView, FrameLayout.LayoutParams(artSz, artSz, Gravity.CENTER))
                    root.addView(artWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) })
                }

                val titleTv = TextView(context).apply {
                    text = "No media playing"
                    setTextColor(fgColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val artistTv = TextView(context).apply {
                    text = ""
                    setTextColor(subColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                infoCol.addView(titleTv)
                infoCol.addView(artistTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2); bottomMargin = dp(10)
                })

                val timeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val elapsedTv = TextView(context).apply {
                    text = "0:00"; setTextColor(subColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }
                val durTv = TextView(context).apply {
                    text = "0:00"; setTextColor(subColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                }
                timeRow.addView(elapsedTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                timeRow.addView(durTv)

                val seekBar = SeekBar(context).apply {
                    max = 1000
                    runCatching {
                        progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        thumbTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(80, 140, 165, 178))
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (fromUser && lastDurationMs > 0L) {
                                elapsedTv.text = formatPopupTime((lastDurationMs * progress) / 1000L)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) { isSeeking = true }
                        override fun onStopTrackingTouch(sb: SeekBar?) {
                            isSeeking = false
                            if (lastDurationMs > 0L) {
                                onSeekTo((lastDurationMs * (sb?.progress ?: 0)) / 1000L)
                                handler.postDelayed({ syncState?.invoke() }, 180L)
                            }
                        }
                    })
                }
                infoCol.addView(seekBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                infoCol.addView(timeRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                })

                // Transport buttons
                val ctrlRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                fun iconBtn(icon: BentoIcon, sz: Int, bg: Int, tint: Int, action: () -> Unit): FrameLayout {
                    return FrameLayout(context).apply {
                        background = GradientDrawable().apply { setColor(bg); cornerRadius = 999f }
                        addView(ImageView(context).apply {
                            setImageDrawable(BentoIconDrawable.forContext(context, icon, tint))
                        }, FrameLayout.LayoutParams(dp(sz), dp(sz), Gravity.CENTER))
                        BentoMotion.attachSpringPress(this, 0.90f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
                        setOnClickListener {
                            BentoMotion.pulsePop(this)
                            if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                            action()
                            handler.postDelayed({ syncState?.invoke() }, 180L)
                        }
                    }
                }
                val prevView = iconBtn(BentoIcon.PREV, 22, chipBg, fgColor, onPrev)
                val playIcon = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.PLAY, activeIconColor))
                }
                val playView = FrameLayout(context).apply {
                    background = GradientDrawable().apply { setColor(accentColor); cornerRadius = 999f }
                    addView(playIcon, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                    BentoMotion.attachSpringPress(this, 0.90f, { hapticsEnabled }, BentoMotion.HapticKind.TICK)
                    setOnClickListener {
                        BentoMotion.pulsePop(this)
                        if (hapticsEnabled) BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        onPlayPause()
                        handler.postDelayed({ syncState?.invoke() }, 180L)
                    }
                }
                val nextView = iconBtn(BentoIcon.NEXT, 22, chipBg, fgColor, onNext)
                ctrlRow.addView(prevView, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(18) })
                ctrlRow.addView(playView, LinearLayout.LayoutParams(dp(64), dp(50)))
                ctrlRow.addView(nextView, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(18) })
                infoCol.addView(ctrlRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                })

                // Inline Volume row (matching Axion 2.9 PopupVolumeRow)
                val volRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val volIconLow = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME_MUTE, subColor))
                }
                val volSeek = SeekBar(context).apply {
                    max = 100
                    progress = (readVolume() * 100f).roundToInt().coerceIn(0, 100)
                    runCatching {
                        progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        thumbTintList = android.content.res.ColorStateList.valueOf(accentColor)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(80, 140, 165, 178))
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) onVolumeChange(p / 100f)
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) { isVolDragging = true }
                        override fun onStopTrackingTouch(sb: SeekBar?) { isVolDragging = false }
                    })
                }
                val volIconHigh = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.VOLUME, subColor))
                }
                volRow.addView(volIconLow, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) })
                volRow.addView(volSeek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                volRow.addView(volIconHigh, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
                infoCol.addView(volRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                root.addView(
                    infoCol,
                    if (isLandscape) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                )

                syncState = {
                    val m = readMedia()
                    titleTv.text = m.title?.takeIf { it.isNotBlank() } ?: "No media playing"
                    artistTv.text = m.artist.orEmpty()
                    artistTv.visibility = if (artistTv.text.isNullOrBlank()) View.GONE else View.VISIBLE
                    playIcon.setImageDrawable(
                        BentoIconDrawable.forContext(context, if (m.playing) BentoIcon.PAUSE else BentoIcon.PLAY, activeIconColor)
                    )
                    lastDurationMs = m.durationMs.coerceAtLeast(0L)
                    if (!isSeeking) {
                        seekBar.isEnabled = lastDurationMs > 0L
                        seekBar.progress = if (lastDurationMs > 0L) ((m.positionMs * 1000L) / lastDurationMs).toInt().coerceIn(0, 1000) else 0
                        elapsedTv.text = formatPopupTime(m.positionMs.coerceAtLeast(0L))
                        durTv.text = formatPopupTime(lastDurationMs)
                    }
                    if (!isVolDragging) {
                        volSeek.progress = (readVolume() * 100f).roundToInt().coerceIn(0, 100)
                    }
                    val bmp = m.art
                    if (bmp != null && !bmp.isRecycled) {
                        val gen = runCatching { bmp.generationId }.getOrDefault(System.identityHashCode(bmp))
                        val sz = bmp.width * 31 + bmp.height
                        if (gen != lastArtGen || sz != lastArtSize) {
                            lastArtGen = gen; lastArtSize = sz
                            val proc = MediaArtUtils.process(bmp, trimLetterbox, cardBg)
                            artView.setPadding(0, 0, 0, 0)
                            artView.setImageBitmap(proc.croppedThumb)
                        }
                    } else if (lastArtGen != 0) {
                        lastArtGen = 0; lastArtSize = 0
                        val p = dp(36)
                        artView.setPadding(p, p, p, p)
                        artView.setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.MUSIC, fgColor))
                    }
                }
                syncState?.invoke()

                val scrollWrap = ScrollView(context).apply {
                    addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                }
                scrollWrap
            },
            onShown = { dialog ->
                // Apply AxionOS 2.9 window blur behind (radius 90px, dim 0.25f) when supported
                runCatching {
                    dialog.window?.let { win ->
                        val maxW = dp(if (isLandscape) 640 else 420)
                        val targetW = (dm.widthPixels * 0.90f).roundToInt().coerceAtMost(maxW)
                        win.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
                        if (blurOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.attributes = win.attributes.apply { blurBehindRadius = 90 }
                            win.setDimAmount(0.25f)
                        } else {
                            win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                            win.setDimAmount(0.65f)
                        }
                    }
                }
                alive = true
                handler.postDelayed(tick, 850L)
            },
            onCleanup = {
                alive = false
                handler.removeCallbacks(tick)
            }
        )
    }

    private fun formatPopupTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(java.util.Locale.US, "%d:%02d", min, sec)
    }

    private fun makePill(
        context: Context,
        label: String,
        bgColor: Int,
        fgColor: Int,
        radius: Float,
        hapticsEnabled: Boolean,
        onClick: (View) -> Unit
    ): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            val d = context.resources.displayMetrics.density
            setPadding((16 * d).roundToInt(), 0, (16 * d).roundToInt(), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = radius
            }
            BentoMotion.attachSpringPress(this, 0.92f, { hapticsEnabled })
            setOnClickListener { onClick(this) }
        }
}
