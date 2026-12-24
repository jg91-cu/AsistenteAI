package com.example.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class IncomingBankSms(
    val sender: String,
    val body: String,
    val timestampMs: Long
)

object BancaSmsEventBus {
    private val _events = MutableSharedFlow<IncomingBankSms>(extraBufferCapacity = 24)
    val events: SharedFlow<IncomingBankSms> = _events.asSharedFlow()

    fun emit(sms: IncomingBankSms) {
        _events.tryEmit(sms)
    }
}

class BancaSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val grouped = linkedMapOf<String, StringBuilder>()
        var latestTimestamp = System.currentTimeMillis()
        for (msg in messages) {
            val sender = msg.displayOriginatingAddress ?: msg.originatingAddress.orEmpty()
            val bodyPart = msg.displayMessageBody ?: msg.messageBody.orEmpty()
            if (msg.timestampMillis > 0L) {
                latestTimestamp = msg.timestampMillis
            }
            grouped.getOrPut(sender) { StringBuilder() }.append(bodyPart)
        }
        for ((sender, bodyBuilder) in grouped) {
            val body = bodyBuilder.toString().trim()
            if (body.isNotBlank()) {
                BancaSmsEventBus.emit(
                    IncomingBankSms(
                        sender = sender.trim(),
                        body = body,
                        timestampMs = latestTimestamp
                    )
                )
            }
        }
    }
}
