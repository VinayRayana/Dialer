package com.biscphone.models

sealed class Events {
    data object RefreshCallLog : Events()
}
