package demo

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object ModelVault {
    internal lateinit var activeKey:SecretKey
        private set
    private const val alias="phoneuse.model.v1"
    fun load(context:Context):String {
        val input=File(context.dataDir,"session.key")
        val vault=AtomicFile(File(context.noBackupFilesDir,"model.v1"))
        val clear=if(input.exists())try{input.readText().trim()}finally{check(input.delete())} else null
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        val key=store.getKey(alias,null) as? SecretKey ?: run{
            check(clear!=null){"缺少手机凭据，请重新配置"}
            KeyGenerator.getInstance("AES","AndroidKeyStore").run{
                init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }
        activeKey=key
        fun cipher()=Cipher.getInstance("AES/GCM/NoPadding")
        if(clear!=null){
            check(clear.length in 16..512 && clear.none{it.isWhitespace()})
            val c=cipher().apply{init(Cipher.ENCRYPT_MODE,key)}
            check(c.iv.size==12)
            val blob=c.iv+c.doFinal(clear.toByteArray())
            val stream=vault.startWrite()
            try{stream.write(blob);vault.finishWrite(stream)}
            catch(e:Exception){vault.failWrite(stream);throw e}
        }
        val sealed=vault.readFully()
        check(sealed.size in 44..540)
        return cipher().run{
            init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,sealed,0,12))
            String(doFinal(sealed,12,sealed.size-12),Charsets.UTF_8)
        }
    }
}
