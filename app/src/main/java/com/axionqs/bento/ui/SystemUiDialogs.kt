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
                val w = (context.resources.displayMetrics.widthPixels * 0.90f).roundToInt()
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

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F5172228"))
                        cornerRadius = dpF(28)
                        setStroke(dp(1), Color.parseColor("#2B414D"))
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
                        setColor(if (isOn) accentColor else Color.parseColor("#253640"))
                        cornerRadius = 999f
                    }
                }
                val iconView = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(
                        context,
                        BentoIcon.FLASHLIGHT,
                        if (isOn) Color.parseColor("#0E1A22") else Color.WHITE
                    ).apply {
                        cutoutColor = if (isOn) accentColor else Color.parseColor("#253640")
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
                    setTextColor(Color.parseColor("#F2F7FA"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                })
                val pct = if (maxLevel > 1) "${((currentLevel / maxLevel.toFloat()) * 100f).roundToInt()}%" else if (isOn) "On" else "Off"
                val subTv = TextView(context).apply {
                    text = if (maxLevel > 1) "Brightness · $pct" else "Status · $pct"
                    setTextColor(Color.parseColor("#9FB4BF"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
                titleCol.addView(subTv)
                head.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                val presetChips = mutableListOf<Pair<Int, Button>>()
                fun syncUi() {
                    val badgeBg = if (isOn) accentColor else Color.parseColor("#253640")
                    iconBadge.background = GradientDrawable().apply {
                        setColor(badgeBg)
                        cornerRadius = 999f
                    }
                    iconView.setImageDrawable(BentoIconDrawable.forContext(
                        context,
                        BentoIcon.FLASHLIGHT,
                        if (isOn) Color.parseColor("#0E1A22") else Color.WHITE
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
                            setColor(if (active) accentColor else Color.parseColor("#22333D"))
                            cornerRadius = dpF(999)
                        }
                        btn.setTextColor(Color.parseColor(if (active) "#0E1A22" else "#E6F1F7"))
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
                        val chip = makePill(context, "$p%", Color.parseColor("#22333D"), Color.parseColor("#E6F1F7"), dpF(999), hapticsEnabled) {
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
                        setTextColor(Color.parseColor("#8FA4B0"))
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
                footer.addView(makePill(context, "Done", accentColor, Color.parseColor("#0E1A22"), dpF(999), hapticsEnabled) {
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

        showDialogSafely(
            context = context,
            cardBuilder = { dialog ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F5172228"))
                        cornerRadius = dpF(28)
                        setStroke(dp(1), Color.parseColor("#2B414D"))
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
                        setColor(if (enabled) accentColor else Color.parseColor("#253640"))
                        cornerRadius = 999f
                    }
                }
                val iconView = ImageView(context).apply {
                    setImageDrawable(BentoIconDrawable.forContext(
                        context, BentoIcon.WIFI,
                        if (enabled) Color.parseColor("#0E1A22") else Color.WHITE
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
                    setTextColor(Color.parseColor("#F2F7FA"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                })
                val statusTv = TextView(context).apply {
                    text = readConnectedDetails()
                    setTextColor(Color.parseColor("#9FB4BF"))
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
                val scrollLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(235)).apply {
                    bottomMargin = dp(10)
                }

                fun populateNetworks() {
                    listContainer.removeAllViews()
                    if (!enabled) {
                        scrollLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        scroll.layoutParams = scrollLp
                        listContainer.addView(TextView(context).apply {
                            text = "Turn on Wi-Fi to see nearby networks"
                            setTextColor(Color.parseColor("#8FA4B0"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setPadding(dp(6), dp(14), dp(6), dp(14))
                            gravity = Gravity.CENTER
                        })
                        return
                    }

                    scrollLp.height = dp(235)
                    scroll.layoutParams = scrollLp

                    val curSsid = readConnectedSsid()
                    if (!curSsid.isNullOrBlank()) {
                        val activeRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = GradientDrawable().apply {
                                setColor(Color.argb(46, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                                cornerRadius = dpF(18)
                                setStroke(dp(1), Color.argb(95, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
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
                            setTextColor(Color.parseColor("#F2F7FA"))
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
                            setTextColor(Color.parseColor("#8FA4B0"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            setPadding(dp(6), dp(2), dp(6), dp(6))
                        })
                    } else if (curSsid.isNullOrBlank()) {
                        listContainer.addView(TextView(context).apply {
                            text = "Scanning for Wi-Fi networks…"
                            setTextColor(Color.parseColor("#8FA4B0"))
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
                                setColor(Color.parseColor("#1E2C34"))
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
                            setImageDrawable(BentoIconDrawable.forContext(context, BentoIcon.WIFI, Color.parseColor("#DCEBF2")))
                        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
                        val cols = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                        cols.addView(TextView(context).apply {
                            text = ssid
                            setTextColor(Color.parseColor("#F2F7FA"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        cols.addView(TextView(context).apply {
                            text = "$sigLabel · $secType"
                            setTextColor(Color.parseColor("#8FA4B0"))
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
                            setColor(if (checked) accentColor else Color.parseColor("#253640"))
                            cornerRadius = 999f
                        }
                        iconView.setImageDrawable(BentoIconDrawable.forContext(
                            context, BentoIcon.WIFI,
                            if (checked) Color.parseColor("#0E1A22") else Color.WHITE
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
                footer.addView(makePill(context, "See all", Color.parseColor("#22333D"), Color.parseColor("#DCEBF2"), dpF(999), hapticsEnabled) {
                    dialog.dismiss()
                    onOpenWifiSettings()
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
                footer.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                footer.addView(makePill(context, "Done", accentColor, Color.parseColor("#0E1A22"), dpF(999), hapticsEnabled) {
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
