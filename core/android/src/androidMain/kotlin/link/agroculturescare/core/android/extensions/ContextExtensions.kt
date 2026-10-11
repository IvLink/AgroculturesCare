package link.agroculturescare.core.android.extensions

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import java.util.IdentityHashMap

fun Context.findActivity(): Activity? {
    var current: Context? = this
    val visited = IdentityHashMap<Context, Boolean>()
    while (current != null && visited.put(current, true) == null) {
        when (val context = current) {
            is Activity -> return context
            is ContextWrapper -> current = context.baseContext
            else -> return null
        }
    }
    return null
}
