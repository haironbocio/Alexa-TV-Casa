package com.alexatv.controller.remote

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Barra flotante oficial sobre SYSTEM_ALERT_WINDOW (TYPE_APPLICATION_OVERLAY) anclada en la parte
 * inferior de la pantalla durante el emparejamiento Android TV Remote v2.
 *
 * Motivo técnico verificado en hardware real:
 * `com.google.android.tv.remote.service/.pairing.PairingCodeActivity` cancela la sesión (status=400)
 * en cuanto pierde el primer plano (onStop). Mostrar el campo PIN como overlay permite introducir
 * el código de 6 caracteres sin cerrar nunca la pantalla oficial de emparejamiento de Android TV.
 */
class RemotePairingOverlay(private val context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    @Volatile
    private var rootView: View? = null

    @Volatile
    private var statusTextView: TextView? = null

    fun show(
        onConfirmPin: (String) -> Unit,
        onCancel: () -> Unit
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(appContext)) {
                Log.w(TAG, "No se puede mostrar overlay PIN: falta permiso SYSTEM_ALERT_WINDOW.")
                return@post
            }
            dismissInternal()

            val density = appContext.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()

            val container = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(16), dp(24), dp(18))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EE101826"))
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(2), Color.parseColor("#22D3EE"))
                }
            }

            val title = TextView(appContext).apply {
                text = "Alexa TV Controller — Escribe el código de 6 caracteres mostrado arriba"
                setTextColor(Color.parseColor("#E6EDF3"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }
            container.addView(title)

            val statusLabel = TextView(appContext).apply {
                text = "Mantén abierta la pantalla de arriba mientras confirmas el PIN."
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(4), 0, dp(10))
            }
            statusTextView = statusLabel
            container.addView(statusLabel)

            val row = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val pinInput = EditText(appContext).apply {
                hint = "PIN (ej. 2EB63F)"
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(6))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#475569"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            row.addView(pinInput)

            val confirmBtn = Button(appContext).apply {
                text = "Confirmar PIN"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#16A34A"))
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    val code = pinInput.text?.toString()?.trim()?.uppercase().orEmpty()
                    if (code.length != 6) {
                        statusLabel.text = "El PIN debe tener exactamente 6 caracteres (0-9, A-F)."
                        statusLabel.setTextColor(Color.parseColor("#F87171"))
                    } else {
                        statusLabel.text = "Verificando PIN $code..."
                        statusLabel.setTextColor(Color.parseColor("#38BDF8"))
                        onConfirmPin(code)
                    }
                }
            }
            row.addView(confirmBtn)

            val cancelBtn = Button(appContext).apply {
                text = "Cerrar"
                isAllCaps = false
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#334155"))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    dismissInternal()
                    onCancel()
                }
            }
            row.addView(cancelBtn)

            container.addView(row)

            val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                dp(740),
                WindowManager.LayoutParams.WRAP_CONTENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(32)
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            }

            runCatching {
                windowManager?.addView(container, params)
                rootView = container
                pinInput.requestFocus()
            }.onFailure { ex ->
                Log.w(TAG, "No se pudo añadir overlay de emparejamiento: ${ex.message}")
            }
        }
    }

    fun updateStatus(message: String, isError: Boolean = false) {
        mainHandler.post {
            statusTextView?.apply {
                text = message
                setTextColor(
                    Color.parseColor(if (isError) "#F87171" else "#4ADE80")
                )
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        val view = rootView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        rootView = null
        statusTextView = null
    }

    companion object {
        private const val TAG = "RemotePairingOverlay"
    }
}
