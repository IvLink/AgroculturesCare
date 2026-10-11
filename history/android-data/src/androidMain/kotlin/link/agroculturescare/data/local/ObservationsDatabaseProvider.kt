package link.agroculturescare.data.local

import android.content.Context
import link.agroculturescare.core.android.resources.ResourceOwner

internal class ObservationsDatabaseProvider(context: Context, private val resources: ResourceOwner) {
    private val context = context.applicationContext
    fun create() = resources.own(ObservationsDatabase(context)) { it.close() }
}
