package org.example.codexdock

import org.json.JSONObject

internal data class AutoThread(val id:String,val title:String)
internal data class AutoMessage(val id:String,val text:String,val assistant:Boolean,val time:Long=System.currentTimeMillis())
internal data class AutoApproval(val id:String,val text:String,val canAllow:Boolean=true)
/** Tokens bind every voice reply / approval to the subscription which displayed it. */
internal class AutoState {
 var epoch=0; private set
 var thread:String=""; private set
 var ready=false
 var turn=""
 val messages=mutableListOf<AutoMessage>()
 val asyncStates=linkedMapOf<String,String>()
 val questions=linkedMapOf<String,QuestionRequest>()
 val approvals=linkedMapOf<String,AutoApproval>()
 fun select(id:String){epoch++;thread=id;ready=false;turn="";messages.clear();approvals.clear();questions.clear();asyncStates.clear()}
 fun disconnected(){epoch++;ready=false;turn="";approvals.clear();questions.clear()}
 fun accepts(id:String,token:Int)=ready&&thread==id&&epoch==token
 fun updateAsyncStates(r:JSONObject){
  val states=r.optJSONObject("asyncStates")?:return
  states.keys().forEach{asyncStates[it]=states.getString(it)}
  questions.values.toList().filter{it.asyncTurn!=null}.forEach{q->val state=asyncStates[q.id]?:q.answerState;if(state in listOf("answered","dismissed"))questions.remove(q.id)else questions[q.id]=q.copy(answerState=state)}
 }
 fun add(item:JSONObject,turnId:String=turn,includeQuestions:Boolean=true):AutoMessage? {
  if(includeQuestions)QuestionRequest.fromAsync(item,turnId,epoch)?.let{q->val state=asyncStates[q.id]?:q.answerState;if(state in listOf("answered","dismissed"))questions.remove(q.id)else questions[q.id]=q.copy(answerState=state)}
  val type=item.optString("type")
  val body=when(type){
   "agentMessage"->item.optString("text")
   "userMessage"->{val a=item.optJSONArray("content");(0 until (a?.length()?:0)).mapNotNull{a?.optJSONObject(it)?.optString("text")}.joinToString("\n")}
   else->return null
  }
  if(body.isBlank())return null
  val id=item.optString("id");if(id.isBlank())return null
  val msg=AutoMessage(id,body,type=="agentMessage")
  val idx=messages.indexOfFirst{it.id==id}
  if(idx>=0)messages[idx]=msg else messages.add(msg)
  while(messages.size>20)messages.removeAt(0)
  return msg
 }
 fun takeQuestion(id:String,token:Int,request:String,answers:Map<String,String>):QuestionRequest? {
  if(!accepts(id,token))return null
  val q=questions[request]?:return null
  if(!q.validAnswers(answers))return null
  return questions.remove(request)
 }
 fun takeApproval(id:String,token:Int,request:String):AutoApproval? = if(accepts(id,token))approvals.remove(request) else null
}
