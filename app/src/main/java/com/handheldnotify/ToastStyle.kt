package com.handheldnotify

import android.content.Context

/** Look of the toast. The choice is made on the STYLE page and kept in preferences. */
enum class ToastStyle {
    /** Dark rounded card with a purple accent. */
    MODERN,

    /** Cream pixel window, matching the setup app. */
    RETRO;

    companion object {
        private const val PREFS = "betternotifier"
        private const val KEY = "toast_style"
        private const val KEY_SOLID = "toast_solid"

        /**
         * False (default): the toast is drawn at the system's "obscuring opacity" limit
         * (80 %), so touches under it still reach the game. True: fully opaque; the toast then
         * swallows touches in its own area while it is visible.
         */
        fun isSolid(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SOLID, false)

        fun setSolid(context: Context, solid: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SOLID, solid).apply()
        }

        private const val KEY_SWIPE = "toast_swipe"

        /**
         * True (default): the toast can be dragged toward the screen edge to hide it early.
         * That needs a window that receives touches, so taps on the toast do not reach the
         * game. False: touches pass through the toast (only possible at 80 % opacity).
         */
        fun isSwipeEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SWIPE, true)

        fun setSwipeEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SWIPE, enabled).apply()
        }

        fun load(context: Context): ToastStyle {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == saved } ?: MODERN
        }

        fun save(context: Context, style: ToastStyle) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, style.name).apply()
        }
    }
}

/** Which picture a toast shows. Chosen on the STYLE page. */
enum class ToastIcon {
    /** The built-in chat bubble, whatever the app. */
    BUBBLE,

    /** The icon of the app that sent the notification. */
    APP,

    /**
     * The picture the app attached to the notification - for chat apps usually the sender's
     * avatar or the server icon. Falls back to the app icon when there is none.
     */
    SENDER;

    companion object {
        private const val PREFS = "betternotifier"
        private const val KEY = "toast_icon"

        fun load(context: Context): ToastIcon {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == saved } ?: APP
        }

        fun save(context: Context, icon: ToastIcon) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, icon.name).apply()
        }
    }
}

/** Screen corner the toast appears in. It slides in from the nearer side edge. */
enum class ToastCorner(val top: Boolean, val left: Boolean, val label: String) {
    TOP_LEFT(true, true, "TOP LEFT"),
    TOP_RIGHT(true, false, "TOP RIGHT"),
    BOTTOM_LEFT(false, true, "BOTTOM LEFT"),
    BOTTOM_RIGHT(false, false, "BOTTOM RIGHT");

    companion object {
        private const val PREFS = "betternotifier"
        private const val KEY = "toast_corner"

        fun load(context: Context): ToastCorner {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == saved } ?: BOTTOM_RIGHT
        }

        fun save(context: Context, corner: ToastCorner) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, corner.name).apply()
        }
    }
}

/** Both renderers share the active style's previous choice on first use. */
enum class ToastTheme {
    DARK, LIGHT;

    companion object {
        private const val KEY = "toast_theme"

        fun load(context: Context): ToastTheme {
            val prefs = context.getSharedPreferences("betternotifier", Context.MODE_PRIVATE)
            prefs.getString(KEY, null)?.let { value ->
                entries.firstOrNull { it.name == value }?.let { return it }
            }
            val style = ToastStyle.load(context)
            val old = prefs.getString("toast_theme_$style", null)
            val theme = entries.firstOrNull { it.name == old }
                ?: if (style == ToastStyle.RETRO) LIGHT else DARK
            save(context, theme)
            return theme
        }

        fun save(context: Context, theme: ToastTheme) {
            context.getSharedPreferences("betternotifier", Context.MODE_PRIVATE)
                .edit().putString(KEY, theme.name).apply()
        }
    }
}

/** Which screen toasts appear on when the caller does not name one. TOP is the default display. */
enum class ToastScreen {
    TOP,
    BOTTOM;

    companion object {
        private const val PREFS = "betternotifier"
        private const val KEY = "toast_screen"

        fun load(context: Context): ToastScreen {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == saved } ?: TOP
        }

        fun save(context: Context, screen: ToastScreen) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, screen.name).apply()
        }
    }
}
