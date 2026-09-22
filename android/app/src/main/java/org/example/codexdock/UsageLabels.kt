package org.example.codexdock

import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal fun normalizeFontSize(value:Float):Float=if(value.isFinite())value.roundToInt().coerceIn(8,22).toFloat() else 11f
internal fun remainingPercent(used:Double):Int=if(used.isFinite())(100-used).roundToInt().coerceIn(0,100) else 0
internal fun limitLabel(minutes:Int?):String=when {
 minutes==null||minutes<=0 -> "Zeitraum nicht verfügbar"
 minutes==10080 -> "Wochenlimit"
 minutes%1440==0 -> "${minutes/1440}-Tage-Limit"
 minutes%60==0 -> "${minutes/60}-Stunden-Limit"
 minutes>=60 -> "${minutes/60} Std. ${minutes%60} Min. Limit"
 else -> "$minutes-Minuten-Limit"
}
internal fun creditsLabel(credits:JSONObject?,locale:Locale=Locale.getDefault()):String {
 if(credits==null)return "Credits: nicht verfügbar"
 if(credits.optBoolean("unlimited"))return "Credits: unbegrenzt"
 val balance=credits.clean("balance").toBigDecimalOrNull()
 if(balance!=null){val f=NumberFormat.getNumberInstance(locale);f.maximumFractionDigits=balance.scale().coerceIn(0,12);return "Credits: ${f.format(balance)} verbleibend"}
 return if(credits.has("hasCredits")&&!credits.optBoolean("hasCredits"))"Keine Credits verfügbar" else "Credits: Guthaben nicht verfügbar"
}
