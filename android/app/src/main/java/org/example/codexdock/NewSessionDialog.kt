package org.example.codexdock

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private fun JSONObject.values(key:String):List<String> {
 val rows=optJSONArray(key)?:return emptyList()
 return (0 until rows.length()).map{rows.getString(it)}
}

@Composable private fun Choice(label:String,value:String,options:List<String>,enabled:Boolean,onChange:(String)->Unit){
 var open by remember { mutableStateOf(false) }
 Column {
  Text(label,style=MaterialTheme.typography.labelMedium)
  Box {
   OutlinedButton(onClick={open=true},enabled=enabled&&options.isNotEmpty(),modifier=Modifier.fillMaxWidth()){Text(value.ifBlank{"Auswählen …"})}
   DropdownMenu(expanded=open,onDismissRequest={open=false},modifier=Modifier.heightIn(max=260.dp)){
    options.forEach{option->DropdownMenuItem(text={Text(option)},onClick={onChange(option);open=false})}
   }
  }
 }
}

@Composable fun NewSessionDialog(data:JSONObject?,branchData:JSONObject?,busy:Boolean,status:String,onBranches:(String)->Unit,onCreate:(JSONObject)->Unit,onDismiss:()->Unit){
 var mode by remember { mutableStateOf("existing") }
 var cwd by remember { mutableStateOf("") }
 var folder by remember { mutableStateOf("") }
 var title by remember { mutableStateOf("") }
 var repo by remember { mutableStateOf("") }
 var base by remember { mutableStateOf("") }
 var branch by remember { mutableStateOf("") }
 val branches=if(branchData?.optString("repository")==repo)branchData.values("branches") else emptyList()
 LaunchedEffect(repo,mode){base="";if(repo.isNotBlank()&&mode=="worktree")onBranches(repo)}
 val ready=data!=null && when(mode){"existing"->cwd.isNotBlank();"folder"->folder.isNotBlank();else->folder.isNotBlank()&&repo.isNotBlank()&&base in branches&&branch.isNotBlank()}
 AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("Neue Session")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Choice("Arbeitsbereich",when(mode){"existing"->"Vorhandener Ordner";"folder"->"Neuer Projektordner";else->"Neuer Git-Worktree"},listOf("Vorhandener Ordner","Neuer Projektordner","Neuer Git-Worktree"),!busy){mode=when(it){"Vorhandener Ordner"->"existing";"Neuer Projektordner"->"folder";else->"worktree"}}
  if(data==null)Text("Arbeitsordner werden geladen …")
  if(mode=="existing") {
   Choice("Vorhandene Arbeitsordner / Worktrees",cwd,data?.values("folders").orEmpty(),!busy){cwd=it}
   OutlinedTextField(cwd,{cwd=it},enabled=!busy,label={Text("Oder absoluter WSL-Pfad")},singleLine=true)
  } else {
   Text("Anlegen unter ${data?.optString("root").orEmpty()}",style=MaterialTheme.typography.bodySmall)
   OutlinedTextField(folder,{if(it.length<=80)folder=it},enabled=!busy,label={Text("Neuer Ordnername")},singleLine=true)
   if(mode=="worktree"){
    Choice("Repository",repo,data?.values("repositories").orEmpty(),!busy){repo=it}
    Choice("Ausgangsbranch",base,branches,!busy){base=it}
    OutlinedTextField(branch,{if(it.length<=100)branch=it},enabled=!busy,label={Text("Neuer Branchname")},singleLine=true)
    Text("Es wird ein neuer Branch angelegt. Vorhandene Branches und Dateien werden nicht überschrieben.",style=MaterialTheme.typography.bodySmall)
   }
  }
  OutlinedTextField(title,{if(it.length<=200)title=it},enabled=!busy,label={Text("Titel (optional)")},placeholder={Text("Standard: Ordnername")},singleLine=true)
  Text(status,style=MaterialTheme.typography.bodySmall)
 }},confirmButton={Button(enabled=ready&&!busy,onClick={onCreate(JSONObject().put("cwd",cwd).put("title",title).put("workspaceMode",mode).put("folderName",folder).put("repository",repo).put("baseBranch",base).put("branch",branch))}){Text(if(busy)"Wird erstellt …" else "Erstellen")}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Abbrechen")}})
}
