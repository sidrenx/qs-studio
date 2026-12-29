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

    fun dismissActive() {
        runCatching { activeDialogRef?.get()?.dismiss() }
        activeDialogRef = null
    }

    private fun createFloatingDialog(context: Context): Dialog {
        dismissActive()
        val dialog = Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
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
        activeDialogRef = WeakReference(dialog)
        return dialog
    }

    private fun showDialogSafely(dialog: Dialog) {
        val candidates = intArrayOf(
            2009, // TYPE_KEYGUARD_DIALOG (floats over shade & lockscreen inside SystemUI)
            2020, // TYPE_VOLUME_OVERLAY
            2008, // TYPE_SYSTEM_DIALOG
            2038  // TYPE_APPLICATION_OVERLAY
        )
        for (t in candidates) {
            val ok = runCatching {
                dialog.window?.setType(t)
                dialog.show()
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    fun showTorchIntensityDialog(
        context: Context,
        cameraManager: CameraManager?,
        torchCameraId: String?,
        flashlightController: Any?,
        initialOn: Boolean,
        accentColor: Int = Color.parseColor("#B7DEFA"),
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

        val dialog = createFloatingDialog(context)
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
            ))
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

        fun syncBadge() {
            iconBadge.background = GradientDrawable().apply {
                setColor(if (isOn) accentColor else Color.parseColor("#253640"))
                cornerRadius = 999f
            }
            iconView.setImageDrawable(BentoIconDrawable.forContext(
                context,
                BentoIcon.FLASHLIGHT,
                if (isOn) Color.parseColor("#0E1A22") else Color.WHITE
            ))
            val p = if (maxLevel > 1) "${((currentLevel / maxLevel.toFloat()) * 100f).roundToInt()}%" else if (isOn) "On" else "Off"
            subTv.text = if (maxLevel > 1) {
                if (isOn) "Brightness · $p" else "Off · Ready ($p)"
            } else {
                if (isOn) "On" else "Off"
            }
        }

        val sw = Switch(context).apply {
            isChecked = isOn
            setOnCheckedChangeListener { _, checked ->
                BentoMotion.performHaptic(this, if (checked) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TOGGLE_OFF)
                applyTorch(checked, currentLevel)
                syncBadge()
            }
        }
        head.addView(sw)
        card.addView(head)

        if (maxLevel > 1) {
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
                            if (!sw.isChecked) sw.isChecked = true
                            syncBadge()
                            BentoMotion.performHaptic(this@apply, BentoMotion.HapticKind.TICK)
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
                val chip = makePill(context, "$p%", "#22333D", "#E6F1F7", dpF(999)) {
                    BentoMotion.performHaptic(it, BentoMotion.HapticKind.TAP)
                    seek.progress = (targetLv - 1).coerceIn(0, maxLevel - 1)
                    applyTorch(true, targetLv)
                    if (!sw.isChecked) sw.isChecked = true
                    syncBadge()
                }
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

        // Done button
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        footer.addView(makePill(context, "Done", colorToHex(accentColor), "#0E1A22", dpF(999)) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        card.addView(footer)

        dialog.setContentView(card)
        showDialogSafely(dialog)
    }

    fun showWifiFloatingDialog(
        context: Context,
        wifiManager: WifiManager?,
        accentColor: Int = Color.parseColor("#B7DEFA"),
        onOpenWifiSettings: () -> Unit,
        onStateChanged: () -> Unit = {}
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).roundToInt()
        fun dpF(v: Int) = v * d

        val wm = wifiManager
        val dialog = createFloatingDialog(context)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5172228"))
                cornerRadius = dpF(28)
                setStroke(dp(1), Color.parseColor("#2B414D"))
            }
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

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

        fun populateNetworks() {
            listContainer.removeAllViews()
            if (!enabled) {
                listContainer.addView(TextView(context).apply {
                    text = "Turn on Wi-Fi to see nearby networks"
                    setTextColor(Color.parseColor("#8FA4B0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(6), dp(14), dp(6), dp(14))
                    gravity = Gravity.CENTER
                })
                return
            }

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
                    .take(8)
            }.getOrDefault(emptyList())

            if (scans.isNotEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Available networks"
                    setTextColor(Color.parseColor("#8FA4B0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(dp(6), dp(2), dp(6), dp(6))
                })
            }

            scans.forEach { sr ->
                @Suppress("DEPRECATION")
                val ssid = sr.SSID
                val secured = sr.capabilities.contains("WPA") || sr.capabilities.contains("WEP") || sr.capabilities.contains("SAE")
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
                        BentoMotion.performHaptic(this, BentoMotion.HapticKind.TAP)
                        // Try connecting directly if already saved; else jump to Wi-Fi Settings
                        val connectedSaved = tryConnectSavedNetwork(wm, ssid)
                        if (connectedSaved) {
                            statusTv.text = "Connecting to $ssid…"
                            postDelayed({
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
                    text = if (secured) "$sigLabel · Secured" else "$sigLabel · Open"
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
                BentoMotion.performHaptic(this, if (checked) BentoMotion.HapticKind.TOGGLE_ON else BentoMotion.HapticKind.TOGGLE_OFF)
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
                    statusTv.text = readConnectedDetails()
                    if (checked) runCatching { @Suppress("DEPRECATION") wm?.startScan() }
                    populateNetworks()
                    onStateChanged()
                }, 1200L)
            }
        }
        head.addView(sw)
        card.addView(head)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        scroll.addView(listContainer)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(235)).apply {
            bottomMargin = dp(10)
        })

        // Footer buttons: See all / Settings + Done
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        footer.addView(makePill(context, "See all", "#22333D", "#DCEBF2", dpF(999)) {
            dialog.dismiss()
            onOpenWifiSettings()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        footer.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(makePill(context, "Done", colorToHex(accentColor), "#0E1A22", dpF(999)) {
            dialog.dismiss()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        card.addView(footer)

        if (enabled) runCatching { @Suppress("DEPRECATION") wm?.startScan() }
        populateNetworks()

        dialog.setContentView(card)
        showDialogSafely(dialog)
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

    private fun makePill(context: Context, label: String, bgHex: String, fgHex: String, radius: Float, onClick: (View) -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            val d = context.resources.displayMetrics.density
            setPadding((16 * d).roundToInt(), 0, (16 * d).roundToInt(), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = radius
            }
            BentoMotion.attachSpringPress(this, 0.92f)
            setOnClickListener { onClick(this) }
        }

    private fun colorToHex(color: Int): String =
        String.format("#%06X", 0xFFFFFF and color)
}
