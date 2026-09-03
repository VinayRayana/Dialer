package org.fossify.phone.models

sealed class Events {
    data object RefreshCallLog : Events()
    data object CallActivityResumed : Events()
    data object CallActivityPaused : Events()
}
