package org.example.codexdock

import org.json.JSONObject

internal data class QuestionOption(val label:String,val description:String)
internal data class QuestionField(val id:String,val header:String,val text:String,val secret:Boolean,val options:List<QuestionOption>)
internal data class QuestionRequest(val id:String,val fields:List<QuestionField>,val blocking:Boolean,val phoneEpoch:Int?=null,val asyncTurn:String?=null,val answerState:String="open",val sourceId:String=id) {
 fun validAnswers(values:Map<String,String>)=fields.isNotEmpty() && fields.all { !values[it.id].isNullOrBlank() && values.getValue(it.id).length<=4000 }
 companion object {
  fun fromAsync(item:JSONObject,turn:String,epoch:Int?=null):QuestionRequest? {
   if(item.optString("type")!="agentMessage"||item.optString("delivery")!="async")return null
   val rows=item.optJSONArray("questions")?:return null
   if(rows.length() !in 1..10||turn.isBlank()||item.optString("id").isBlank())return null
   return try {
    val fields=(0 until rows.length()).map{n->val q=rows.getJSONObject(n);val title=q.getString("title");require(title.isNotBlank());val opts=q.optJSONArray("options");QuestionField(n.toString(),"",title,false,(0 until (opts?.length()?:0)).map{QuestionOption(opts!!.getString(it),"")})}
    QuestionRequest(turn+"\n"+item.getString("id"),fields,false,epoch,turn,item.optString("dockAnswerState").ifBlank{"open"},item.getString("id"))
   }catch(_:Exception){null}
  }

  fun parse(id:String,p:JSONObject,epoch:Int?=null):QuestionRequest {
   require(id.isNotBlank())
   val a=p.getJSONArray("questions");require(a.length() in 1..10)
   val fields=(0 until a.length()).map { i ->
    val q=a.getJSONObject(i);val options=q.optJSONArray("options")
    QuestionField(q.getString("id"),q.optString("header"),q.getString("question"),q.optBoolean("isSecret"),
     (0 until (options?.length()?:0)).map { j -> val o=options!!.getJSONObject(j);QuestionOption(o.getString("label"),o.optString("description")) })
   }
   require(fields.all{it.id.isNotBlank()} && fields.map{it.id}.distinct().size==fields.size)
   return QuestionRequest(id,fields,p.optBoolean("isBlocking",true),epoch)
  }
 }
}
