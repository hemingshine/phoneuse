package demo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.widget.*
import android.app.AlertDialog
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

fun Activity.column()=LinearLayout(this).apply{
    orientation=LinearLayout.VERTICAL
    setBackgroundColor(Color.rgb(240,245,248))
    setPadding(28,0,28,0)
    setOnApplyWindowInsetsListener { v,i ->
        v.setPadding(28,i.getInsets(WindowInsets.Type.systemBars()).top+24,28,10);i
    }
    setContentView(this)
}
fun LinearLayout.label(s:String,size:Int=16)=TextView(context).also{
    it.text=s; it.textSize=size.toFloat();it.setTextColor(Color.rgb(24,54,76))
    it.setPadding(8,12,8,12); addView(it)
}
fun LinearLayout.btn(s:String,click:()->Unit)=Button(context).also{
    it.text=s;it.textSize=14f;it.setOnClickListener{click()};addView(it)
}
class Pad:Activity(){
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        val token=intent.getStringExtra("token")?:return finish()
        val layout=column()
        layout.label("测试便签 V2",23).contentDescription="pad:$token:$taskId"
        val field=EditText(this).apply{
            contentDescription="draft";isSingleLine=true;showSoftInputOnFocus=false
        }
        layout.addView(field)
        val save=layout.btn("保存到本次会话"){}
        save.contentDescription="save"
        layout.label("已保存",14)
        val result=layout.label("",19)
        result.contentDescription="result"
        result.minHeight=64
        save.setOnClickListener{result.text=field.text.toString()}
    }
}

// Separate from the instrumentation fixture above. No input is accepted from intents.
class Notes:Activity(){
    private lateinit var db:SQLiteDatabase
    private var editor:EditText?=null
    private var editing:Long?=null
    private var original=""
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        db=openOrCreateDatabase("notes.db",MODE_PRIVATE,null)
        db.execSQL("CREATE TABLE IF NOT EXISTS notes(id INTEGER PRIMARY KEY AUTOINCREMENT, body TEXT NOT NULL, modified INTEGER NOT NULL)")
        if(b?.containsKey("draft")==true)edit(b.getLong("id").takeIf{it>0},b.getString("original").orEmpty(),b.getString("draft").orEmpty())
        else showList()
    }
    override fun onSaveInstanceState(out:Bundle){
        editor?.let{
            out.putLong("id",editing?:0L)
            out.putString("original",original)
            out.putString("draft",it.text.toString())
        }
        super.onSaveInstanceState(out)
    }
    override fun onDestroy(){db.close();super.onDestroy()}
    private fun showList(status:String=""){
        editor=null
        val layout=column()
        layout.label("本地便签",23)
        layout.btn("新建便签"){edit(null,"")}
        if(status.isNotEmpty())layout.label(status)
        val list=ListView(this)
        val notes=mutableListOf<Pair<Long,String>>()
        db.rawQuery("SELECT id,body FROM notes ORDER BY modified DESC,id DESC",null).use{
            while(it.moveToNext())notes.add(it.getLong(0) to it.getString(1))
        }
        if(notes.isEmpty())layout.label("暂无便签")
        list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,notes.map{it.second})
        list.setOnItemClickListener{_,_,i,_->val (id,body)=notes[i];edit(id,body)}
        layout.addView(list)
    }
    private fun edit(id:Long?,body:String,draft:String=body){
        editing=id
        original=body
        val layout=column()
        layout.label(if(id==null)"新建便签" else "编辑便签",22)
        val field=EditText(this).apply{
            hint="便签内容"
            minLines=3;maxLines=7
            gravity=Gravity.TOP
            setText(draft)
            showSoftInputOnFocus=this@Notes.display?.displayId==Display.DEFAULT_DISPLAY
        }
        editor=field
        layout.addView(field)
        layout.btn("保存便签"){
            val text=field.text.toString()
            if(editor!==field)return@btn
            if(text.isBlank()){field.error="请输入内容";return@btn}
            val values=ContentValues().apply{put("body",text);put("modified",System.currentTimeMillis())}
            val saved=runCatching{
                if(id==null)db.insertOrThrow("notes",null,values)>0
                else db.update("notes",values,"id=? AND body=?",arrayOf(id.toString(),body))==1
            }.getOrDefault(false)
            if(saved)showList("便签已保存") else field.error="保存失败，请重新核对原便签"
        }
        layout.btn("返回列表"){leaveEditor()}
        if(id!=null)layout.btn("删除便签"){
            AlertDialog.Builder(this).setMessage("确定删除这条便签？").setNegativeButton("取消",null)
                .setPositiveButton("删除"){_,_->
                    val changed=db.delete("notes","id=? AND body=?",arrayOf(id.toString(),body))
                    showList(if(changed==1)"已删除" else "原便签已改变，未删除")
                }.show()
        }
    }
    private fun leaveEditor(){
        if(editor?.text.toString()==original)showList()
        else AlertDialog.Builder(this).setMessage("放弃未保存的修改？").setNegativeButton("继续编辑",null)
            .setPositiveButton("放弃修改"){_,_->showList()}.show()
    }
    @Deprecated("Activity back integration")
    override fun onBackPressed(){if(editor==null)super.onBackPressed() else leaveEditor()}
}
