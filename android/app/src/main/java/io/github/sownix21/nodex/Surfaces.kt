package io.github.sownix21.nodex

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.util.Locale

val Ink = Color(BuildConfig.INK)
val Mint = Color(BuildConfig.MINT)
val Muted = Color(0xffa2b8be)
val Iris = Color(0xffabaaf4)
val Paper = Color(0xffedf5f4)
val Rim = Color.White.copy(alpha=.12f)
val SurfaceShape = RoundedCornerShape(20.dp)

@Composable fun Glass(modifier: Modifier=Modifier, content: @Composable ColumnScope.()->Unit) {
    Column(modifier.fillMaxWidth().clip(SurfaceShape)
        .background(Brush.linearGradient(listOf(Color(0xffa1d5d1).copy(alpha=.105f),Color(0xff687e9b).copy(alpha=.045f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha=.19f),Rim.copy(alpha=.065f),Rim)),SurfaceShape)
        .padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
}
@Composable fun Ambient() {
    Canvas(Modifier.fillMaxSize().background(Ink)) {
        drawRect(Brush.radialGradient(listOf(Color(BuildConfig.TEAL_GLOW),Color.Transparent),Offset(size.width*.12f,-size.height*.13f),size.maxDimension*.83f))
        drawRect(Brush.radialGradient(listOf(Color(BuildConfig.IRIS_GLOW),Color.Transparent),Offset(size.width*1.1f,size.height*.91f),size.maxDimension*.72f))
    }
}
@Composable fun Glyph(icon:Mark,label:String?,tint:Color=Mint,size:Dp=20.dp) {
    Icon(androidx.compose.ui.res.painterResource(icon.resource),label,Modifier.size(size),tint=tint)
}
@Composable fun IconTile(icon:Mark,tint:Color=Mint) {
    Box(Modifier.size(39.dp).background(tint.copy(alpha=.09f),RoundedCornerShape(12.dp))
        .border(1.dp,tint.copy(alpha=.17f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){Glyph(icon,null,tint)}
}
@Composable fun SectionTitle(title:String, detail:String?=null) {
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
        Text(title,color=Paper,fontSize=22.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.6).sp)
        if(detail!=null) Text(detail,color=Muted,fontSize=12.sp)
    }
}
@Composable fun Mono(text:String,color:Color=Muted) = Text(text,color=color,fontSize=12.sp,fontFamily=FontFamily.Monospace,
    maxLines=2,overflow=TextOverflow.Ellipsis)
@Composable fun DotStatus(label:String) {
    val color=when(label){"Online"->Mint; "Connecting","Reconnecting","Verify identity"->Color(0xffffcc83); "Offline"->Color(0xfff5a39c);else->Muted}
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Box(Modifier.size(7.dp).background(color,CircleShape));Text(label,color=color,fontSize=11.sp,fontWeight=FontWeight.Medium)
    }
}
fun pct(value:Float?)=value?.let{String.format(Locale.getDefault(),"%.1f%%",it)} ?: "—"
fun rate(value:Double?)=value?.let{if(it>=1024) String.format(Locale.getDefault(),"%.1f MiB/s",it/1024) else String.format(Locale.getDefault(),"%.1f KiB/s",it)} ?: "—"

@Composable fun Lines(points:List<Sample>,network:Boolean=false) {
    Canvas(Modifier.fillMaxWidth().height(if(network) 78.dp else 118.dp)){
        for(i in 0..4) drawLine(Color.White.copy(alpha=.065f),Offset(0f,size.height*i/4),Offset(size.width,size.height*i/4))
        if(points.size<2)return@Canvas
        val first=points.first().at
        val span=(points.last().at-first).coerceAtLeast(1)
        val ceiling=if(network) points.maxOf{maxOf(it.rxRate?:0.0,it.txRate?:0.0)}.toFloat().coerceAtLeast(1f) else 100f
        fun trace(color:Color,get:(Sample)->Float?){
            var prev:Offset?=null
            for(s in points){
                val p=get(s)?.let{Offset(size.width*(s.at-first)/span,size.height*(1-it.coerceIn(0f,ceiling)/ceiling))}
                if(prev!=null && p!=null){
                    val area=Path().apply {moveTo(prev.x,size.height);lineTo(prev.x,prev.y);lineTo(p.x,p.y);lineTo(p.x,size.height);close()}
                    drawPath(area,Brush.verticalGradient(listOf(color.copy(alpha=.15f),color.copy(alpha=.008f))))
                    drawLine(color,prev,p,1.8.dp.toPx(),StrokeCap.Round)
                }
                prev=p
            }
        }
        trace(Color(if(network) BuildConfig.RX else BuildConfig.CPU)){if(network) it.rxRate?.toFloat() else it.cpu}
        trace(Color(if(network) BuildConfig.TX else BuildConfig.RAM)){if(network) it.txRate?.toFloat() else it.ram}
    }
}
