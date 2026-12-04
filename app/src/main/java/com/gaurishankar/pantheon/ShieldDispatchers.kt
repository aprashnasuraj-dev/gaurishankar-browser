package com.gaurishankar.pantheon

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob

/** Exactly two serialized workers shared by every Shield component. */
@OptIn(ExperimentalCoroutinesApi::class)
object ShieldDispatchers {
    val analysis: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val analysisScope: CoroutineScope = CoroutineScope(SupervisorJob() + analysis)
    val ioScope: CoroutineScope = CoroutineScope(SupervisorJob() + io)
}
