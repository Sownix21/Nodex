package io.github.sownix21.nodex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import kotlinx.coroutines.*

@Composable fun FilesPane(session: Session) {
    var path by remember { mutableStateOf(".") }
    var absolute by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<RemoteEntry>()) }
    var selected by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if(uri!=null) scope.launch {
            busy=true
            try { withContext(Dispatchers.IO) { withFiles(session) { sc ->
                context.contentResolver.openOutputStream(uri,"wt")!!.use { sc.get(ChannelSftpPath.literal(selected),it) }
            } }; message="Download complete" }
            catch(e:Exception){message=e.localizedMessage.orEmpty()} finally { busy=false }
        }
    }
    LaunchedEffect(path,refresh) {
        busy=true; message=""; entries=emptyList()
        try {
            val result=withContext(Dispatchers.IO) { withFiles(session) { sc ->
                val resolved=sc.realpath(path)
                val list=mutableListOf<RemoteEntry>()
                sc.ls(ChannelSftpPath.literal(resolved),ChannelSftp.LsEntrySelector { e ->
                    if(e.filename!="." && e.filename!="..") list+=RemoteEntry(e.filename,e.attrs.isDir,e.attrs.size)
                    ChannelSftp.LsEntrySelector.CONTINUE
                })
                resolved to list.sortedWith(compareByDescending<RemoteEntry>{it.dir}.thenBy{it.name})
            } }; absolute=result.first; entries=result.second
        } catch(e:CancellationException) { throw e } catch(e:Exception){message=e.localizedMessage.orEmpty()} finally {busy=false}
    }
    Glass {
        Text(absolute.ifEmpty{path},color=Mint)
        Row {
            TextButton(enabled=!busy && absolute!="/",onClick={ path=absolute.substringBeforeLast('/').ifEmpty{"/"} }){Text("Parent")}
            TextButton(enabled=!busy,onClick={refresh++}) {Text("Refresh")}
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(message.isNotBlank()) Text(message,color=Muted)
        if(!busy && entries.isEmpty() && message.isBlank()) Text("Empty directory",color=Muted)
        LazyColumn { items(entries,key={it.name}) { e ->
            ListItem(headlineContent={Text(e.name)},supportingContent={Text(if(e.dir) "Folder" else "${e.size} bytes · Download")},
                colors=ListItemDefaults.colors(containerColor=androidx.compose.ui.graphics.Color.Transparent),
                modifier=Modifier.clickable(enabled=!busy){
                    val target=absolute.trimEnd('/')+"/"+e.name
                    if(e.dir) path=target else { selected=target; save.launch(e.name) }
                })
        } }
    }
}

private object ChannelSftpPath {
    fun literal(path:String)=path.replace("\\","\\\\").replace("*","\\*").replace("?","\\?")
}
