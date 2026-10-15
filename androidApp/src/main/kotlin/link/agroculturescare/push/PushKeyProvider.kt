package link.agroculturescare.push

import javax.crypto.SecretKey

fun interface PushKeyProvider { fun key(): SecretKey }
