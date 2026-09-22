package org.example.codexdock
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil

// Current-state banners: repeated refreshes update instead of stacking popups.
internal fun usageWarnings(data:JSONObject):List<String>{
 val out=mutableListOf<Pair<Int,String>>()
 val buckets=data.optJSONArray("limits")
 for(i in 0 until (buckets?.length()?:0)){
  val b=buckets!!.optJSONObject(i)?:continue
  for(key in listOf("primary","secondary")){
   val w=b.optJSONObject(key)?:continue
   if(!w.has("usedPercent")||w.isNull("usedPercent"))continue
   val used=w.optDouble("usedPercent",Double.NaN)
   if(!used.isFinite()||used<0||used>100)continue
   val remaining=100-used
   if(remaining>10)continue
   val tier=if(remaining<=0)0 else if(remaining<=5)5 else 10
   val label=limitLabel(if(w.isNull("windowDurationMins"))null else w.optInt("windowDurationMins"))
   val reset=w.optLong("resetsAt",0)
   val until=if(reset>0)" · Reset: "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(reset*1000)) else ""
   val amount=if(remaining<=0)"Kontingent ausgeschöpft" else "Nur noch ${ceil(remaining).toInt()} % verfügbar (≤ $tier %)"
   out.add(tier to "${b.optString("name","Codex")} · $label: $amount$until")
  }
 }
 val result=out.sortedBy{it.first}.map{it.second}.distinct().toMutableList()
 if(data.has("availableResets")&&!data.isNull("availableResets")){
  val n=data.optLong("availableResets")
  if(n>0)result.add("$n Limit-Reset${if(n==1L)"" else "s"} verfügbar. Bei Bedarf in der Codex-CLI mit /usage auswählen.")
 }
 return result
}
