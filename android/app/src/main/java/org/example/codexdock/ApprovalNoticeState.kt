package org.example.codexdock

/** Stable tags deduplicate periodic refreshes; resolved requests are withdrawn. */
internal class ApprovalNoticeState {
 data class Changes(val add:Set<String>,val remove:Set<String>)
 private var shown=emptySet<String>()
 fun update(thread:String,requests:Set<String>,foreground:Boolean):Changes {
  val wanted=if(foreground||thread.isBlank())emptySet() else requests.map{"approval:$thread:$it"}.toSet()
  val change=Changes(wanted-shown,shown-wanted);shown=wanted;return change
 }
 fun clear():Set<String> = shown.also{shown=emptySet()}
}
