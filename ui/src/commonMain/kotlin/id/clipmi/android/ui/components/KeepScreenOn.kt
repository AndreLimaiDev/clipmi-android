package id.clipmi.android.ui.components

import androidx.compose.runtime.Composable

/** Layar tidak mati otomatis selama komposabel ini tampil (perangkat utama sinkron). */
@Composable
expect fun KeepScreenOn()
