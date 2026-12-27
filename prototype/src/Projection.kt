package demo

object Projection {
    fun axis(value:Int,size:Int):Int{
        require(value in 0..1000 && size>0)
        return ((value.toLong()*(size-1)+500)/1000).toInt()
    }
    fun stable(x:Int,y:Int,w:Int,h:Int,a:(Int,Int)->Int,b:(Int,Int)->Int):Boolean{
        if(x !in 0 until w || y !in 0 until h)return false
        for(i in maxOf(0,x-24)..minOf(w-1,x+24) step 2)
            for(j in maxOf(0,y-24)..minOf(h-1,y+24) step 2)
                if(a(i,j)!=b(i,j))return false
        return true
    }
    fun input(goal:String,value:String):String?{
        if(value.isBlank() || value.length>64 || value.any{it.isISOControl()})return null
        val index=goal.indexOf(value,ignoreCase=true)
        return if(index<0)null else goal.substring(index,index+value.length)
    }
}
