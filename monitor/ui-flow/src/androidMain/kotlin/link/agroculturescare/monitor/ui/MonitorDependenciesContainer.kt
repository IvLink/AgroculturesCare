package link.agroculturescare.monitor.ui

import link.agroculturescare.monitor.domain.MonitorApi

class MonitorDependenciesContainer(
    val api: MonitorApi,
    val externalNavigator: MonitorExternalNavigator,
)
