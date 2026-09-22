package org.example.codexdock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun QuestionCard(q:QuestionRequest,answers:Map<String,String>,enabled:Boolean,onAnswer:(String,String)->Unit,onSubmit:()->Unit,onDismiss:()->Unit={}){
 Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("Codex fragt",style=MaterialTheme.typography.titleMedium)
  Text(if(q.answerState=="uncertain")"Zustellung unklar. Bitte Verlauf prüfen; nicht erneut senden." else if(q.blocking)"Wartet auf deine Antwort" else "Du kannst diese Rückfrage beantworten, ohne laufende Arbeit anzuhalten.",style=MaterialTheme.typography.bodySmall)
  q.fields.forEach { field ->
   val value=answers[q.id+":"+field.id].orEmpty()
   if(field.header.isNotBlank())Text(field.header,style=MaterialTheme.typography.labelLarge)
   Text(field.text)
   field.options.forEach { option ->
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled){onAnswer(field.id,option.label)}.padding(vertical=4.dp)){
     RadioButton(selected=value==option.label,onClick=null,enabled=enabled)
     Column(Modifier.padding(start=8.dp).weight(1f)){
      Text(option.label)
      if(option.description.isNotBlank())Text(option.description,style=MaterialTheme.typography.bodySmall)
     }
    }
   }
   OutlinedTextField(value=value,onValueChange={if(it.length<=4000)onAnswer(field.id,it)},enabled=enabled,
    modifier=Modifier.fillMaxWidth(),label={Text(if(field.options.isEmpty())"Deine Antwort" else "Antwort oder eigene Eingabe")},
    visualTransformation=if(field.secret)PasswordVisualTransformation()else VisualTransformation.None)
  }
  Button(onClick=onSubmit,enabled=enabled&&q.answerState=="open"&&q.validAnswers(q.fields.associate{it.id to answers[q.id+":"+it.id].orEmpty()})){Text("Antwort senden")}
  if(q.asyncTurn!=null)TextButton(onClick=onDismiss,enabled=enabled){Text("Frage ausblenden")}
 }}
}
