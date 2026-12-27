package demo

// Inspect only the icon band, above the counter. Ignore isolated pixels and solid backgrounds.
internal data class IconSample(val colored:Int,val pixels:Int,val changed:Int){
    val highlighted get()=colored>=28 && colored*4<pixels*3
    fun summary()=when{
        highlighted->"图标区域有明显彩色高亮"
        colored<=5->"图标区域为灰阶，无彩色高亮"
        else->"颜色不确定"
    }
}
internal fun iconSample(x:Int,y:Int,w:Int,h:Int,pixel:(Int,Int)->Int,prior:((Int,Int)->Int)?=null):IconSample{
    var colored=0
    var changed=0
    var pixels=0
    for(j in maxOf(y-23,0)..minOf(h-1,y+5))for(i in maxOf(x-18,0)..minOf(w-1,x+18)){
        val rgb=pixel(i,j)
        val r=rgb shr 16 and 255
        val g=rgb shr 8 and 255
        val b=rgb and 255
        if(maxOf(r,g,b)-minOf(r,g,b)>=70)colored++
        if(prior!=null){
            val old=prior(i,j)
            if(kotlin.math.abs(r-(old shr 16 and 255))+kotlin.math.abs(g-(old shr 8 and 255))+
                kotlin.math.abs(b-(old and 255))>=100)changed++
        }
        pixels++
    }
    return IconSample(colored,pixels,changed)
}

internal enum class ButtonReading { OFF, ON, CHANGED, UNCHANGED, UNKNOWN }

// A receipt has to describe the same target in both frames. Counts are never a state.
internal fun readButton(pair:Boolean,matched:Boolean,confidence:Int,before:String,after:String,enabled:Boolean,ack:Boolean,first:IconSample?=null,last:IconSample?=null):ButtonReading{
    if(!matched || confidence !in 85..100)return ButtonReading.UNKNOWN
    if(before=="ON")return ButtonReading.ON
    if(before!="OFF" || !enabled || first?.highlighted==true)return ButtonReading.UNKNOWN
    if(!pair)return ButtonReading.OFF
    return when{
        after=="ON" && (last==null || last.changed>=18 || ack) || after=="UNKNOWN" && ack ->ButtonReading.CHANGED
        after=="OFF" ->ButtonReading.UNCHANGED
        else->ButtonReading.UNKNOWN
    }
}

// The same observation drives the navigation summary, displayed options and dispatch gate.
data class ControlState(val selected:Boolean=false,val checked:Boolean?=null,
                        val enabled:Boolean=true,val detail:String="",val visual:String?=null,val obscured:Boolean=false,val role:String=""){
    fun onSurface(surface:String,matched:Boolean)=copy(obscured=surface=="loading" || surface=="overlay" && !matched)
    val active get()=selected || checked==true || visual=="selected"
    fun reversible(nativeClickable:Boolean,confidence:Int):Boolean=
        role !in setOf("编辑字段","导航标签","输入框") && nativeClickable && enabled && !obscured && (selected || checked==true) && checked!=false &&
            visual=="selected" && confidence>=80
    val readOnly get()=obscured || active || !enabled || visual=="disabled"
    val evidence get()=listOfNotNull(
        role.takeIf{it.isNotBlank()},
        if(obscured)"当前层不可操作" else null,
        if(!enabled)"系统禁用" else null,
        if(selected)"系统已选中" else null,
        checked?.let{when(role){
            "编辑字段"->if(it)"正在编辑" else "非当前编辑字段，已显示的值仍有效"
            "开关"->if(it)"开关已开启" else "开关已关闭"
            else->if(it)"系统已勾选" else "系统未勾选"
        }},
        detail.takeIf{it.isNotBlank()}?.let{"状态描述 "+it.take(55)},
        visual?.let{"视觉 $it"},
        if(checked==false && visual=="selected" && role!="编辑字段")"来源不一致，不能认定已完成" else null
    ).joinToString("，")
    fun describe(label:String):String{
        val name=label.take(85)
        return if(evidence.isEmpty())name else "$name【$evidence】"
    }
}

const val STATE_RULES="""判断按钮状态优先看截图中的勾选、填充、高亮和同排对照，原生状态只作定位与防误触辅助，不能把缺少勾选属性当作未选。先核对对象身份、当前状态、用户希望的状态和未完成数量。控件存在不代表需要操作。禁止普通点击已选中、已勾选、遮挡或禁用目标，不能用坐标绕过。仅当原话明确要求关闭或取消当前状态，才可按 LOCAL 申请专门的 DESELECT，经独立复核及手机授权策略检查。
区分原本符合、此次已改变、仍需处理和未知。原本符合不能说成本次新增。用户要求新增时跳过已有对象；要求最终状态时可按证据计入。重复看到同一对象不可重复计数。
一个对象已处理而整体未完成时，比较继续浏览、选择其他对象和返回上层的作用，不重复当前对象。证据不足或冲突时补充观察，不猜测，不把禁用当成成功。"""

fun controlLabel(subject:String?,label:String,cue:String?)=
    listOfNotNull(subject,label,cue).filter{it.isNotBlank()}.joinToString(" · ")

fun observedStates(rows:List<Pair<String,ControlState>>)=rows.filter{(_,s)->
    s.active || s.checked!=null || s.detail.isNotBlank() || !s.enabled
}.map{(label,s)->s.describe(label)}

fun stateSummary(items:List<Pair<String,ControlState>>):String=items
    .filter{it.second.evidence.isNotEmpty()}
    .sortedByDescending{it.second.readOnly}
    .map{it.second.describe(it.first)}.distinct().joinToString(" / ").take(1800)


// Ignore stand-alone timers only when enough other text identifies the same scene.
// Never substitute this heuristic for checks before a write or an authorized click.
private val ticking=Regex("""[0-9]{1,2}:[0-9]{2}(:[0-9]{2})?""")
internal fun timerChange(before:String,after:String)=ticking.matches(before) && ticking.matches(after)
internal fun backObservation(imeBefore:Boolean,imeAfter:Boolean,windowChanged:Boolean,sameLayer:Boolean)=when{
    windowChanged->"应用窗口变化，核对是否到目的层"
    imeBefore && !imeAfter->"键盘已收起，不能据此认定已退页"
    sameLayer->"已发系统返回，未观察到换页"
    else->"画面内容改变，尚未确认返回目标"
}

fun sceneIdentity(labels:List<String>):String{
    val fixed=labels.filterNot{it.isBlank() || it=="无文字图标" || ticking.matches(it)}
    if(fixed.distinct().size<3)return ""
    return fixed.hashCode().toUInt().toString(16)
}

class InvalidFrameDescription(val category:String="格式不完整"):Exception()
suspend fun <T> readFrameSafely(read:suspend(Boolean)->T,allowRetry:suspend()->Boolean):T{
    try{return read(false)}catch(_:InvalidFrameDescription){
        if(!allowRetry())throw YieldToUser("截图解析不完整，未授权重试")
    }
    return try{read(true)}catch(e:InvalidFrameDescription){
        throw YieldToUser("截图已获取，但两次识别均未通过（"+e.category+"），未执行操作")
    }
}
