package org.example.codexdock
import org.junit.Assert.*
import org.junit.Test
class ConsoleRowsTest{
 @Test fun groupsConsecutiveToolsButNeverSwallowsAnswerOrUserInput(){
  val entries=listOf(Entry("u","question",kind="userMessage"),Entry("t1","command",kind="commandExecution"),Entry("t2","file",kind="fileChange"),Entry("a","final answer",true),Entry("t3","later",kind="commandExecution"))
  val rows=consoleRows(entries)
  assertEquals(listOf(1,2,1,1),rows.map{it.size})
  assertEquals(entries,rows.flatten())
  assertEquals("a",rows[2].single().id)
 }
 @Test fun appendingToolKeepsGroupAnchorStable(){
  val first=Entry("first","command",kind="commandExecution")
  val rows=consoleRows(listOf(first,Entry("second","command",kind="commandExecution")))
  assertEquals(first.id,rows.single().first().id)
 }
}
