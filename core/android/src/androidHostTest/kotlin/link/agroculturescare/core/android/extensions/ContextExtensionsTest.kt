package link.agroculturescare.core.android.extensions

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
internal class ContextExtensionsTest {
    @Test
    fun `when context is Activity then same Activity is returned`() = withActivity { activity ->
        assertSame(activity, activity.findActivity())
    }

    @Test
    fun `when Activity is nested in wrappers then base Activity is returned`() = withActivity { activity ->
        val wrapped = ContextWrapper(ContextWrapper(ContextWrapper(activity)))
        assertSame(activity, wrapped.findActivity())
    }

    @Test
    fun `when context is application then no Activity is returned`() {
        val application: Context = RuntimeEnvironment.getApplication()
        assertNull(application.findActivity())
    }

    @Test
    fun `when wrappers end at application then no Activity is returned`() {
        val wrapped = ContextWrapper(ContextWrapper(RuntimeEnvironment.getApplication()))
        assertNull(wrapped.findActivity())
    }

    @Test(timeout = 5_000)
    fun `when wrapper points to itself then traversal terminates without Activity`() {
        val context = LinkContext(RuntimeEnvironment.getApplication())
        context.next = context
        assertNull(context.findActivity())
    }

    @Test(timeout = 5_000)
    fun `when wrapper chain enters a multi node cycle then traversal terminates without Activity`() {
        val first = LinkContext(RuntimeEnvironment.getApplication())
        val second = LinkContext(first)
        first.next = second
        assertNull(ContextWrapper(first).findActivity())
    }

    @Test
    fun `when wrapper has null base then no Activity is returned`() {
        val context = LinkContext(RuntimeEnvironment.getApplication())
        context.next = null
        assertNull(context.findActivity())
    }

    @Test
    fun `when distinct wrappers compare equal then identity traversal still reaches Activity`() = withActivity { activity ->
        val inner = EqualContext(activity)
        val outer = EqualContext(inner)
        assertSame(activity, outer.findActivity())
    }

    @Test
    fun `when wrapper chain is deep then traversal does not consume recursive stack`() = withActivity { activity ->
        var context: Context = activity
        repeat(20_000) { context = ContextWrapper(context) }
        assertSame(activity, context.findActivity())
    }

    private fun withActivity(block: (Activity) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private class LinkContext(base: Context) : ContextWrapper(base) {
        var next: Context? = base
        override fun getBaseContext(): Context? = next
    }

    private class EqualContext(base: Context) : ContextWrapper(base) {
        override fun equals(other: Any?): Boolean = other is EqualContext
        override fun hashCode(): Int = 1
    }
}
