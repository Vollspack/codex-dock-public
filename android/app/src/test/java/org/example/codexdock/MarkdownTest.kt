package org.example.codexdock

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.*
import org.junit.Test

class MarkdownTest {
 @Test fun rendersReportedBoldExample(){
  val text=markdownBlocks("Heute **keine Änderungen, die ein Broker-Update benötigen.**").single().text
  assertEquals("Heute keine Änderungen, die ein Broker-Update benötigen.",text.text)
  assertTrue(text.spanStyles.any{it.item.fontWeight==FontWeight.Bold && it.start==6})
 }
 @Test fun nestedEmphasisAndCodeRemainDistinct(){
  val text=markdownBlocks("**fett und *kursiv*** sowie `a_b **literal**`").single().text
  assertEquals("fett und kursiv sowie a_b **literal**",text.text)
  assertTrue(text.spanStyles.any{it.item.fontStyle==FontStyle.Italic})
  assertTrue(text.spanStyles.any{it.item.fontFamily==FontFamily.Monospace})
 }
 @Test fun headingsListsAndQuotes(){
  val blocks=markdownBlocks("## Titel\n\n3. Drei\n4. Vier\n\n- Eins\n  - Zwei\n\n> Zitat")
  assertEquals(2,blocks.first().heading)
  assertEquals(listOf("Titel","3. Drei","4. Vier","• Eins","  • Zwei","Zitat"),blocks.map{it.text.text})
  assertTrue(blocks.last().quote)
 }
 @Test fun codePreservesWhitespaceAndLiterals(){
  val block=markdownBlocks("```kotlin\n  val x = \"**a**\"\n\tprintln(x)\n```").single()
  assertTrue(block.code);assertEquals("kotlin",block.language)
  assertEquals("  val x = \"**a**\"\n\tprintln(x)\n",block.text.text)
  assertTrue(block.text.spanStyles.isEmpty())
 }
 @Test fun incompleteStreamStaysVisible(){
  assertEquals("noch **nicht fertig",markdownBlocks("noch **nicht fertig").single().text.text)
  val block=markdownBlocks("```bash\necho test").single()
  assertTrue(block.code);assertEquals("echo test\n",block.text.text)
 }
 @Test fun linksOnlyAllowWebNavigation(){
  val link=markdownBlocks("[Download](https://example.com/app)").single().text
  assertEquals("Download",link.text);assertEquals(1,link.getLinkAnnotations(0,link.length).size)
  for(url in listOf("javascript:alert(1)","file:///etc/passwd","intent://example","https://user:pass@example.com","/local/file"))assertFalse(safeMarkdownUrl(url))
  assertTrue(safeMarkdownUrl("https://example.com/app"))
  val unsafe=markdownBlocks("[Öffnen](javascript:evil)").single().text
  assertTrue(unsafe.getLinkAnnotations(0,unsafe.length).isEmpty())
  assertTrue(unsafe.text.contains("javascript:evil"))
 }
 @Test fun htmlAndImagesStayInert(){
  assertEquals("<script>test</script>",markdownBlocks("<script>test</script>").single().text.text.trim())
  assertEquals("[Bild: Beispiel]",markdownBlocks("![Beispiel](https://example.com/pixel.png)").single().text.text)
 }
 @Test fun escapingAndUnicodeSurvive(){
  assertEquals("**wörtlich** 😀",markdownBlocks("\\*\\*wörtlich\\*\\* 😀").single().text.text)
 }
 @Test fun deepNestingDoesNotDropContent(){
  val source="> ".repeat(100)+"Text"
  assertTrue(markdownBlocks(source).joinToString{it.text.text}.contains("Text"))
 }
}
