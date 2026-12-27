package demo

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo as Node

// Replace the entire value in one Android operation. No clipboard, key injection or empty intermediate state.
internal object TextReplace {
    fun value(n:Node):String=if(n.isShowingHintText)"" else n.text?.toString().orEmpty()
    fun write(n:Node,previous:String,desired:String):Boolean{
        check(n.refresh() && n.isVisibleToUser && n.isEditable && n.isEnabled && !n.isPassword)
        check(value(n)==previous){"输入内容已变化，请重新核对"}
        if(previous==desired)return true
        check(Node.AccessibilityAction.ACTION_SET_TEXT in n.actionList){"控件不支持整段替换，已保留原文"}
        return n.performAction(Node.ACTION_SET_TEXT,arguments(desired))
    }
    fun arguments(desired:String)=Bundle().apply{putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,desired)}
    fun matches(s:Screen,original:Node,expected:String):Boolean{
        val it=s.nodes.singleOrNull{it==original && it.windowId==s.window && it.isEditable && !it.isPassword}?:return false
        return it.refresh() && it.isVisibleToUser && value(it)==expected
    }
}
