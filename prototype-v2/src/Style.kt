package demo

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

val ink=0xff102a3c.toInt()
val paper=0xfff1f5f7.toInt()
val mint=0xff75f1ce.toInt()
val teal=0xff086c60.toInt()
val muted=0xff566d7c.toInt()
val pale=0xffd8f3eb.toInt()
val white=Color.WHITE
fun Context.dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
fun View.dp(n:Int)=context.dp(n)
fun View.pad(n:Int){val d=dp(n);setPadding(d,d,d,d)}
fun View.shape(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
fun LinearLayout.space(n:Int){addView(Space(context),dp(n),dp(n))}
fun LinearLayout.line()=LinearLayout(context).also{it.gravity=Gravity.CENTER_VERTICAL;addView(it,-1,-2)}
fun LinearLayout.card(color:Int,p:Int)=LinearLayout(context).also{
    it.orientation=1;it.background=shape(color,20);it.pad(p);addView(it,-1,-2)
}
fun <T:View>T.weight()=apply{layoutParams=LinearLayout.LayoutParams(0,layoutParams.height,1f)}
fun LinearLayout.txt(s:String,size:Int,c:Int,bold:Boolean=false)=TextView(context).also{
    it.text=s;it.textSize=size.toFloat();it.setTextColor(c)
    if(bold)it.typeface=Typeface.DEFAULT_BOLD
    addView(it,-2,-2)
}
fun LinearLayout.action(s:String,bg:Int,fg:Int,click:()->Unit)=Button(context).also{
    it.text=s;it.textSize=14f;it.isAllCaps=false;it.setTextColor(fg);it.typeface=Typeface.DEFAULT_BOLD
    it.stateListAnimator=null;it.minWidth=0;it.minimumWidth=0;it.pad(4)
    it.background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000),shape(bg,12),null)
    it.setOnClickListener{click()}
    addView(it,if(orientation==1)-1 else -2,dp(if(orientation==1)46 else 41))
}
class Mark(c:Context):View(c){
    override fun onDraw(canvas:Canvas){
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=ink}
        val w=width.toFloat()
        canvas.drawRoundRect(0f,0f,w,w,w*.31f,w*.31f,p)
        p.color=mint;p.style=Paint.Style.STROKE;p.strokeWidth=w*.08f
        canvas.drawRoundRect(w*.29f,w*.2f,w*.71f,w*.8f,w*.1f,w*.1f,p)
        p.style=Paint.Style.FILL;canvas.drawCircle(w*.5f,w*.64f,w*.05f,p)
    }
}
