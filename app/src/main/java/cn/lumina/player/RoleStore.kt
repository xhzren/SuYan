package cn.lumina.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.*
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

internal data class Catalog(val roles:List<Role> = emptyList(),val selected:String?=null){
    val current=roles.singleOrNull{it.id==selected}
    init{
        require(selected==null || current!=null)
        require(roles.map{it.id}.distinct().size==roles.size)
    }
    fun save(role:Role,select:Boolean)=Catalog(
        listOf(role)+roles.filterNot{it.id==role.id},if(select)role.id else selected)
    fun remove(role:Role)=Catalog(roles.filterNot{it.id==role.id},selected?.takeUnless{it==role.id})
}

internal object RoleCodec {
    fun encode(book:Catalog):ByteArray {
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use { d->
            d.writeInt(2);d.writeUTF(book.selected.orEmpty());d.writeInt(book.roles.size)
            for(role in book.roles){
                d.writeUTF(role.id);d.writeUTF(role.name)
                d.writeInt(role.cover.size);d.write(role.cover)
                d.writeInt(role.photos.size)
                for(ref in role.photos){
                    ref.vector.forEach{d.writeFloat(it)}
                    ref.xyz.forEach{d.writeFloat(it)}
                    d.writeByte(ref.view.code)
                }
            }
        }
        return bytes.toByteArray()
    }
    fun decode(bytes:ByteArray):Catalog=DataInputStream(bytes.inputStream()).use { d->
        val version=d.readInt()
        require(version in 1..2)
        val selected=d.readUTF().ifEmpty{null}
        val roles=List(d.readInt().also{require(it in 0..100)}){
            val id=d.readUTF();val name=d.readUTF()
            require(id.isNotBlank() && name.length in 1..32)
            val cover=ByteArray(d.readInt().also{require(it in 1..65536)})
            d.readFully(cover)
            val photos=List(d.readInt().also{require(it in 1..MAX_PHOTOS)}){
                val vector=FloatArray(VECTOR_SIZE){d.readFloat()}
                val shape=FloatArray(MESH_SIZE*3){d.readFloat()}
                require(abs(cosine(vector,vector)-1f)<.01f && shape.all{it.isFinite() && abs(it)<4f})
                val view=if(version==1)ViewKind.UNKNOWN else {
                    val code=d.readUnsignedByte()
                    requireNotNull(ViewKind.entries.find{it.code==code})
                }
                ReferenceFace(vector,shape,view)
            }
            Role(id,name,cover,photos)
        }
        require(d.available()==0)
        Catalog(roles,selected)
    }
}

// A null catalog means loading or unreadable. Never treat that as permission
// to apply beauty to every face. All disk and Keystore work runs off the UI.
internal object RoleStore {
    private const val ALIAS="lumina.roles.1"
    private val io=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val listeners=mutableSetOf<()->Unit>()
    private lateinit var file:AtomicFile
    @Volatile var book:Catalog?=null
        private set
    var failed=false
        private set
    private fun key(create:Boolean):SecretKey{
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        check(create)
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }
    private fun read():Catalog {
        if(!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists())return Catalog()
        val bytes=file.readFully()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes,0,12))
        return RoleCodec.decode(cipher.doFinal(bytes,12,bytes.size-12))
    }
    private fun write(next:Catalog){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        val data=cipher.doFinal(RoleCodec.encode(next))
        val out=file.startWrite()
        try{
            out.write(cipher.iv);out.write(data);file.finishWrite(out)
        }catch(e:Throwable){file.failWrite(out);throw e}
    }
    fun watch(ctx:Context,listener:()->Unit){
        listeners.add(listener)
        if(!::file.isInitialized){
            file=AtomicFile(File(ctx.noBackupFilesDir,"roles.dat"))
            load()
        }
    }
    fun unwatch(listener:()->Unit){listeners.remove(listener)}
    private fun publish(next:Catalog?){
        book=next;failed=next==null
        listeners.toList().forEach{it()}
    }
    fun load(){
        failed=false
        io.execute {
            val next=runCatching{read()}.getOrNull()
            main.post{publish(next)}
        }
    }
    // Serialize concurrent activity instances too. Never let an obsolete
    // gallery selection resurrect a role that has since been deleted.
    private var saving=false
    fun update(base:Catalog?,next:Catalog,done:(Boolean)->Unit){
        if(saving || base!==book || (base==null && !failed)){done(false);return}
        saving=true
        io.execute {
            val ok=runCatching{write(next)}.isSuccess
            main.post{
                saving=false
                if(ok)publish(next)
                done(ok)
            }
        }
    }
}
