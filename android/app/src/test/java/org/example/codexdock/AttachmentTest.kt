package org.example.codexdock

import org.junit.Assert.*
import org.junit.Test

class AttachmentTest {
 @Test fun preservesBytesAndSanitizesNames(){
  val bytes=byteArrayOf(0,1,2,-1)
  val file=readAttachment(bytes.inputStream(),"../a\nb.txt","application/octet-stream")
  assertArrayEquals(bytes,file.bytes)
  assertFalse(file.name.contains('/'));assertFalse(file.name.contains('\n'))
 }
 @Test(expected=IllegalArgumentException::class) fun rejectsEmpty(){readAttachment(byteArrayOf().inputStream(),"x","text/plain")}
 @Test(expected=IllegalArgumentException::class) fun rejectsOversized(){readAttachment(ByteArray(MAX_ATTACHMENT_BYTES+1).inputStream(),"x","text/plain")}
 @Test fun acceptsBoundary(){assertEquals(MAX_ATTACHMENT_BYTES,readAttachment(ByteArray(MAX_ATTACHMENT_BYTES).inputStream(),"x","text/plain").bytes.size)}
}
