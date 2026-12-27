package demo

import android.app.UiAutomation
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class PadPort(val ui:UiAutomation,val vd:VirtualDisplay):Port {
    private val id=vd.display.displayId
    private val token=UUID.randomUUID().toString()
    private var owner:Triple<Int,Int,String>?=null
    private val pkg="dev.phoneuse.v2.pad"
    private fun checkDisplay(){
        val d=vd.display
        check(id>0 && d.isValid && d.displayId==id && (d.flags and 6272)==6272){"副屏隔离条件失效"}
    }
    fun launch(){
        checkDisplay()
        val cmd="am start -W --display $id -n $pkg/demo.Pad --es token $token"
        val result=android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd))
            .bufferedReader().use{it.readText()}
        check("Status: ok" in result){"便签启动失败"}
    }
    private fun snapshot():Pair<Page,Map<String,AccessibilityNodeInfo>>{
        checkDisplay()
        val all=ui.windowsOnAllDisplays
        check(all[0]?.none{it.root?.packageName?.toString()==pkg}==true){"主屏冲突或不可见"}
        val w=all[id]?.singleOrNull()
        check(w!=null && w.displayId==id && w.type==AccessibilityWindowInfo.TYPE_APPLICATION){"副屏窗口不唯一"}
        val root=checkNotNull(w.root){"副屏不可读"}
        check(root.refresh() && root.packageName.toString()==pkg){"应用已改变"}
        val nodes=mutableMapOf<String,AccessibilityNodeInfo>()
        fun walk(n:AccessibilityNodeInfo){
            check(n.windowId==w.id && n.packageName.toString()==pkg){"节点来源异常"}
            n.contentDescription?.toString()?.let{check(nodes.put(it,n)==null){"节点重复"}}
            repeat(n.childCount){walk(checkNotNull(n.getChild(it)))}
        }
        walk(root)
        val marker=nodes.keys.singleOrNull{it.startsWith("pad:$token:")}?:error("会话不匹配")
        val task=marker.substringAfterLast(':').toInt()
        val target=Triple(w.id,task,token)
        check(owner==null || owner==target){"窗口或任务变化"}
        owner=target
        val field=nodes.getValue("draft")
        check(field.isEditable && !field.isPassword && nodes.getValue("save").isClickable)
        return Page(id,w.id,task,token,field.text?.toString().orEmpty(),
            nodes.getValue("result").text?.toString().orEmpty()) to nodes
    }
    override fun observe()=snapshot().first
    override suspend fun dispatch(before:Page,action:Action,goal:String){
        val (page,nodes)=snapshot()
        check(page==before){"投递前状态变化"}
        currentCoroutineContext().ensureActive()
        val ok=when(action){
            Action.WRITE -> nodes.getValue("draft").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,goal)})
            Action.SAVE -> nodes.getValue("save").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Action.DONE -> error("无可投递动作")
        }
        check(ok){"动作未确认"}
    }
}
