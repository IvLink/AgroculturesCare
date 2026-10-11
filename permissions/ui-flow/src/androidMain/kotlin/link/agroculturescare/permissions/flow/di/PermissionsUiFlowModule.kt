package link.agroculturescare.permissions.flow.di

import link.agroculturescare.permissions.flow.PermissionSessionViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val permissionsUiFlowModule = module { viewModelOf(::PermissionSessionViewModel) }
