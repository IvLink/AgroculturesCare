package link.agroculturescare.di

import link.agroculturescare.permissions.flow.di.permissionsUiFlowModule
import org.koin.dsl.module

val permissionsAppModule = module { includes(permissionsDomainModule, permissionsUiFlowModule) }
