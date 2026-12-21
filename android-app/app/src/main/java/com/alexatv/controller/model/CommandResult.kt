package com.alexatv.controller.model

enum class CommandStatus {
    OK,
    APP_NOT_INSTALLED,
    PERMISSION_MISSING,
    UNSUPPORTED,
    INVALID_COMMAND,
    ERROR
}

data class IncomingCommandRequest(
    val commandId: String,
    val command: String,
    val source: String = "Backend",
    val payload: Map<String, String> = emptyMap()
)

data class CommandExecutionResult(
    val command: String,
    val status: CommandStatus,
    val message: String,
    val detail: String = "",
    val executedAtMs: Long = System.currentTimeMillis()
) {
    val success: Boolean
        get() = status == CommandStatus.OK
}
