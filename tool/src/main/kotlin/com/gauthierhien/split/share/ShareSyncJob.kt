package com.gauthierhien.split.share

import com.gauthierhien.split.SplitApp
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult

const val SHARE_SYNC_JOB = "share-sync"

/**
 * The one background job of the tool: sends changes that couldn't go out (no connection, relay
 * busy). The system runs it again later, waiting longer each time, until they are sent. Never
 * periodic: once nothing is waiting, it stops.
 */
@LightJob(SHARE_SYNC_JOB)
val shareSyncJob: LightJobHandler = { context, _ ->
    val app = SplitApp.get(context)
    app.sharing.restore()
    when {
        !app.sharing.isPending() -> LightJobResult.Success(outputFilePath = null, message = null)
        !context.connectivity.currentStatus.isConnected -> LightJobResult.Retry
        app.sync.run(pull = false, retry = false) -> LightJobResult.Retry
        else -> LightJobResult.Success(outputFilePath = null, message = null)
    }
}
