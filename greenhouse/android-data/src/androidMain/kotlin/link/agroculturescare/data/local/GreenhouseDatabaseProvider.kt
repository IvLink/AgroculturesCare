package link.agroculturescare.data.local

import android.content.Context
import link.agroculturescare.core.android.resources.ResourceOwner

internal class GreenhouseDatabaseProvider(context: Context, private val resources: ResourceOwner) {
    private val context = context.applicationContext
    fun create() = resources.own(GreenhouseMeasurementsDatabase(context)) { it.close() }
}
