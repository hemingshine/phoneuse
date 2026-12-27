package demo

import android.graphics.*
import android.util.Log
import org.json.JSONObject

// Synthetic offline fixture. No user screen, account state or input is used.
internal object VisionProbe{
    suspend fun run(model:DeepSeek){
        val prompt="""页面有三个无文字图标。找放大镜中心，按整图左上(0,0)右下(1000,1000)返回 JSON {"x":整数,"y":整数}。无法看见时返回 {"missing":true}。"""
        for(i in listOf(-1,0,1,2)){
            try{
                val bitmap=Bitmap.createBitmap(480,800,Bitmap.Config.ARGB_8888)
                val canvas=Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;style=Paint.Style.STROKE;strokeWidth=6f}
                val points=listOf(82f to 135f,376f to 390f,194f to 670f)
                for((j,pt) in points.withIndex()){
                    val (x,y)=pt
                    when((j-i+3)%3){
                        0->{canvas.drawCircle(x-6,y-6,19f,p);canvas.drawLine(x+8,y+8,x+25,y+25,p)}
                        1->canvas.drawRect(x-23,y-23,x+23,y+23,p)
                        2->{canvas.drawLine(x-22,y,x+22,y,p);canvas.drawLine(x,y-22,x,y+22,p)}
                    }
                }
                val o=JSONObject(if(i<0)model.objectives(prompt) else model.visual(prompt,bitmap))
                if(o.optBoolean("missing")){Log.i("PUProbe","trial=$i missing");continue}
                val x=Projection.axis(o.getInt("x"),480)
                val y=Projection.axis(o.getInt("y"),800)
                Log.i("PUProbe","trial=$i predicted=$x,$y target="+points.getOrNull(i))
            }catch(e:Exception){Log.i("PUProbe","trial=$i "+e.message?.take(60))}
        }
    
        fun star(active:Boolean,count:Int):Bitmap{
            val b=Bitmap.createBitmap(160,130,Bitmap.Config.ARGB_8888)
            val c=Canvas(b);c.drawColor(Color.WHITE)
            val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=78f;color=if(active)Color.rgb(245,86,136) else Color.GRAY}
            c.drawText("★",40f,80f,p)
            p.textSize=23f;p.color=Color.GRAY
            c.drawText("收藏 $count",34f,114f,p)
            return b
        }
        for(i in 0..2)try{
            val pair=OutcomeReview.pair(star(false,20),star(i==0,if(i==2)21 else 20),Rect(0,0,160,130))
            val v=OutcomeReview.check(model,"收藏当前作品","同一作品详情页点击收藏，附左右对照。",pair)
            Log.i("PUProbe","review=$i "+v.state+" "+v.evidence.take(90))
        }catch(e:Exception){Log.i("PUProbe","review failed "+e.javaClass.simpleName+" "+e.message?.take(100))}
    }
}
