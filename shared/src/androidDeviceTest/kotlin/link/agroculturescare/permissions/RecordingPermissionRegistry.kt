package link.agroculturescare.permissions

import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import java.util.concurrent.CopyOnWriteArrayList

/** Uses the production launcher/registration machinery, but never starts an OS permission dialog. */
internal class RecordingPermissionRegistry : ActivityResultRegistry(), ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry get() = this
    val launches = CopyOnWriteArrayList<Launch>()

    override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
        check(contract is ActivityResultContracts.RequestMultiplePermissions)
        val permissions = checkNotNull(input as? Array<*>).map { checkNotNull(it as? String) }
        launches += Launch(requestCode, permissions)
    }

    /** Call on Main. A registered launcher, not a direct provider callback, receives this result. */
    fun respond(index: Int, granted: Set<String>) {
        val launch = launches[index]
        check(dispatchResult(launch.requestCode, launch.permissions.associateWith { it in granted }))
    }

    class Launch(val requestCode: Int, val permissions: List<String>)
}
