package org.example.codexdock

import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

internal const val MAX_ATTACHMENT_BYTES = 6 * 1024 * 1024
internal const val MAX_ATTACHMENTS = 3
internal data class Attachment(val id:String=UUID.randomUUID().toString(), val name:String, val mime:String, val bytes:ByteArray)
internal fun readAttachment(input:InputStream,name:String,mime:String):Attachment {
    val output=ByteArrayOutputStream()
    val buffer=ByteArray(8192)
    while(true){
        val count=input.read(buffer)
        if(count<0)break
        require(output.size()+count<=MAX_ATTACHMENT_BYTES){"Maximal 6 MiB pro Nachricht"}
        output.write(buffer,0,count)
    }
    require(output.size()>0){"Leere Dateien werden nicht unterstützt"}
    val safeName=name.replace(Regex("[\\\\/\\p{Cntrl}]"),"_").take(120).ifBlank{"Anhang"}
    return Attachment(name=safeName,mime=mime.take(100),bytes=output.toByteArray())
}
