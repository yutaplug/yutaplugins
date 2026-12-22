package com.github.yutaplug.fixes.newthemes

import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.views.CheckedSetting
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * The themes on Discord's Appearance page, in place of its Light and Dark buttons: a circle for each base theme, then
 * the Nitro themes in a row that scrolls sideways, as newer Discord shows them. [picked] is called with the base
 * theme, or with the Nitro theme (and a null base). [selectedBase] or [selectedNitro] is the theme in use. Between them
 * is a switch for 126.21's own dark theme ([classic]): while it's on, no circle is marked, and picking one turns it off.
 * The user's own gradient ([own], if there is one) is the first Nitro theme. [editOwn] opens its editor: from the row
 * under them, and from its circle while there's none yet or it's the theme in use.
 */
internal class ThemePicker(
    private val context: Context,
    private val selectedBase: BaseTheme?,
    private val selectedNitro: NitroTheme?,
    private val own: NitroTheme?,
    private var classic: Boolean,
    private val recolors: Boolean,
    private val classicChanged: (Boolean) -> Unit,
    private val editOwn: () -> Unit,
    private val picked: (BaseTheme?, NitroTheme?) -> Unit,
) {
    private val ring = ThemeUi.color(context, "colorControlBrandForeground", 0xff5865f2.toInt())
    private val edge = ThemeUi.color(context, "colorBackgroundModifierAccent", 0x7a4f545c)
    private var current: Any? = selectedNitro ?: selectedBase
    private val swatches = ArrayList<Pair<Any, FrameLayout>>()

    private val classicSwitch = Utils.createCheckedSetting(
        context,
        CheckedSetting.ViewType.SWITCH,
        "Old dark theme",
        "Discord 126.21's own dark colors, instead of the themes here. Only on this device.",
    ).apply {
        isChecked = classic
        setOnCheckedListener { on ->
            // Also called when picking a theme turns it off.
            if (on == classic) return@setOnCheckedListener
            classic = on
            mark()
            classicChanged(on)
        }
    }

    fun build(): View {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val bases = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
        }
        for (base in BaseTheme.values()) {
            bases.addView(choice(base, base.label, solid(base)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(bases)
        column.addView(classicSwitch)

        column.addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = "Nitro themes" })
        column.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = if (recolors) {
                    "Synced to your account with Nitro. Without Nitro, the theme stays on this device."
                } else {
                    "Synced to your account with Nitro. Without Nitro, the theme stays on this device. " +
                        "The theme's colors couldn't be loaded on this phone."
                }
                val side = ThemeUi.dp(context, 16)
                setPadding(side, 0, side, ThemeUi.dp(context, 8))
            },
        )

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val side = ThemeUi.dp(context, 8)
            setPadding(side, 0, side, ThemeUi.dp(context, 12))
        }
        val width = ThemeUi.dp(context, 76)
        row.addView(ownChoice(), LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        for (nitro in NitroTheme.ALL) {
            row.addView(choice(nitro, nitro.name, NitroBackdrop(nitro, 0)), LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        column.addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            },
        )
        val (edit, value) = FixOptionsPage.makeValueRow(context, "Custom gradient") { editOwn() }
        value.text = if (own == null) "Create" else "Edit"
        column.addView(edit)
        column.addView(FixOptionsPage.makeSubtext(context, "Make your own theme from up to ${OwnGradient.MAX_COLORS} colors."))
        mark()
        return column
    }

    /** The user's own gradient, or a plus while there's none. */
    private fun ownChoice(): View {
        if (own != null) {
            return choice(own, own.name, NitroBackdrop(own, 0)).apply {
                setOnClickListener { if (!classic && current === own) editOwn() else choose(own) }
            }
        }
        val back = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ThemeUi.faint(context))
            setStroke(ThemeUi.dp(context, 1), edge)
        }
        val icon = DrawableCompat.getThemedDrawableRes(context, Utils.getResId("ic_plus_a60", "attr"), 0)
        val plus = if (icon == 0) null else ContextCompat.getDrawable(context, icon)
        // The icon is 24 dp, in the middle of the 52 dp circle.
        val fill = if (plus == null) back else LayerDrawable(arrayOf(back, InsetDrawable(plus, ThemeUi.dp(context, 14))))
        return choice(OwnGradient, "Custom", fill).apply { setOnClickListener { editOwn() } }
    }

    /** A circle filled with [fill], a ring around it while it's the theme in use, and [label] under it. */
    private fun choice(key: Any, label: String, fill: android.graphics.drawable.Drawable): View {
        val size = ThemeUi.dp(context, 52)
        val gap = ThemeUi.dp(context, 4)
        val holder = FrameLayout(context).apply { setPadding(gap, gap, gap, gap) }
        val circle = View(context).apply {
            background = fill
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }
        holder.addView(circle, FrameLayout.LayoutParams(size, size))
        swatches.add(key to holder)

        val text = TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply {
            text = label
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, ThemeUi.dp(context, 4), 0, 0)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { choose(key) }
        }
    }

    private fun choose(key: Any) {
        current = key
        classic = false
        classicSwitch.isChecked = false
        mark()
        if (key is NitroTheme) picked(null, key) else picked(key as BaseTheme, null)
    }

    /** A base theme's circle: its chat color, with a thin edge so black and white show on any page. */
    private fun solid(base: BaseTheme) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(OPAQUE or base.low)
        setStroke(ThemeUi.dp(context, 1), edge)
    }

    private fun mark() {
        val key = if (classic) null else current
        for ((owner, holder) in swatches) {
            holder.background = if (owner === key) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(ThemeUi.dp(context, 2), ring)
                }
            } else {
                null
            }
        }
    }
}
