package cn.lumina.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.*
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

internal data class Catalog(val roles:List<Role> = emptyList(),val selected:String?=null){
    val pictures=roles.flatMap{role->role.photos.mapNotNull{it.info?.id}+role.targets.map{it.info.id}+
        role.pairs.flatMap{listOf(it.original.info.id,it.beauty.info.id)}}.toSet()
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
    private fun DataOutputStream.photo(info:PhotoInfo){
        writeLong(info.id.mostSignificantBits);writeLong(info.id.leastSignificantBits)
        writeInt(info.width);writeInt(info.height);writeFloat(info.eyeSpan);writeInt(info.missed)
    }
    private fun DataInputStream.photo()=PhotoInfo(UUID(readLong(),readLong()),readInt(),readInt(),readFloat(),readInt())
    private fun DataInputStream.view():ViewKind {
        val code=readUnsignedByte()
        return requireNotNull(ViewKind.entries.find{it.code==code})
    }
    private fun DataOutputStream.measurement(photo:TargetPhoto){
        photo(photo.info);writeByte(photo.view.code)
        with(photo.shape){writeFloat(width);writeFloat(jaw);writeFloat(eyes);writeFloat(nose)}
        writeFloat(photo.light);writeFloat(photo.texture);writeFloat(photo.warmth);writeFloat(photo.contrast)
    }
    private fun DataInputStream.measurement()=TargetPhoto(photo(),view(),
        Proportions(readFloat(),readFloat(),readFloat(),readFloat()),readFloat(),readFloat(),readFloat(),readFloat())
    fun writeReference(d:DataOutputStream,ref:ReferenceFace,version:Int=6){
        ref.vector.forEach{d.writeFloat(it)}
        ref.xyz.forEach{d.writeFloat(it)}
        d.writeByte(ref.view.code)
        val info=ref.info
        d.writeBoolean(info!=null)
        if(info!=null){
            d.photo(info)
            if(version<6)return
            val frame=ref.origin
            d.writeBoolean(frame!=null)
            if(frame!=null){
                d.writeUTF(frame.source);d.writeLong(frame.ptsUs)
                d.writeUTF(frame.digest);d.writeFloat(frame.quality)
            }
        }
    }
    fun readReference(d:DataInputStream,version:Int=6):ReferenceFace {
        val vector=FloatArray(VECTOR_SIZE){d.readFloat()}
        val shape=FloatArray(MESH_SIZE*3){d.readFloat()}
        require(abs(cosine(vector,vector)-1f)<.01f && shape.all{it.isFinite() && abs(it)<4f})
        val view=if(version==1)ViewKind.UNKNOWN else d.view()
        val info=if(version<3)null else when(d.readUnsignedByte()){
            0->null
            1->d.photo()
            else->throw IllegalArgumentException("Invalid photo record")
        }
        val origin=if(version<6 || info==null)null else when(d.readUnsignedByte()){
            0->null
            1->FrameOrigin(d.readUTF(),d.readLong(),d.readUTF(),d.readFloat())
            else->throw IllegalArgumentException("Invalid frame record")
        }
        return ReferenceFace(vector,shape,view,info,origin)
    }
    private fun DataOutputStream.plan(plan:BeautyPlan,version:Int){
        writeUTF(plan.style.name)
        plan.levels.forEach{writeByte(it)}
        if(version>=8)writeShort(plan.locks)
        if(version>=9){
            writeBoolean(plan.tunedFrom!=null)
            plan.tunedFrom?.forEach{writeByte(it)}
        }
    }
    private fun DataInputStream.plan(version:Int)=BeautyPlan(PlanStyle.valueOf(readUTF()),
        List(BeautyPlan.keys.size){readUnsignedByte()},if(version>=8)readUnsignedShort() else 0,
        if(version>=9 && readUnsignedByte().also{require(it<=1)}==1)
            List(BeautyPlan.keys.size){readUnsignedByte()} else null)
    fun encode(book:Catalog):ByteArray {
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use { d->
            // Opening the editor and previewing never migrates a library.
            val version=when{
                book.roles.any{it.plans.needsV9}->9
                book.roles.any{it.plans.hasLocks}->8
                book.roles.any{!it.plans.empty}->7
                book.roles.any{r->r.photos.any{it.origin!=null}}->6
                else->5
            }
            d.writeInt(version);d.writeUTF(book.selected.orEmpty());d.writeInt(book.roles.size)
            for(role in book.roles){
                d.writeUTF(role.id);d.writeUTF(role.name)
                d.writeInt(role.cover.size);d.write(role.cover)
                d.writeInt(role.photos.size)
                role.photos.forEach{writeReference(d,it,version)}
                // Keep the v4–7 record layout readable by older clients.
                d.write(byteArrayOf(0,0,0,0,0,0,65,60,65,50))
                d.writeByte(role.targets.size)
                role.targets.forEach{d.measurement(it)}
                d.writeByte(role.pairs.size)
                for(pair in role.pairs){
                    d.measurement(pair.original);d.measurement(pair.beauty)
                    d.writeFloat(pair.pose.side);d.writeFloat(pair.pose.pitch)
                }
                if(version>=7){
                    d.writeByte(when{role.plans.enabled->1;role.plans.selected!=null->2;else->0})
                    role.plans.selected?.let{d.plan(it,version)}
                    d.writeByte(role.plans.favorites.size)
                    role.plans.favorites.forEach{d.plan(it,version)}
                    if(version>=9){
                        d.writeByte(role.plans.others.size)
                        role.plans.others.forEach{d.plan(it,version)}
                    }
                }
            }
        }
        return bytes.toByteArray()
    }
    fun decode(bytes:ByteArray):Catalog=DataInputStream(bytes.inputStream()).use { d->
        val version=d.readInt()
        require(version in 1..9)
        val selected=d.readUTF().ifEmpty{null}
        val roles=List(d.readInt().also{require(it in 0..100)}){
            val id=d.readUTF();val name=d.readUTF()
            require(id.isNotBlank() && name.length in 1..32)
            val cover=ByteArray(d.readInt().also{require(it in 1..65536)})
            d.readFully(cover)
            val photos=List(d.readInt().also{require(it in 1..MAX_PHOTOS)}){
                readReference(d,version)
            }
            if(version<=3)Role(id,name,cover,photos) else {
                // Validate and discard the retired offsets and reference sliders.
                repeat(6){require(d.readByte().toInt() in -50..50)}
                repeat(4){require(d.readUnsignedByte()<=100)}
                val targets=List(d.readUnsignedByte().also{require(it<=MAX_TARGETS)}){d.measurement()}
                val pairs=if(version<5)emptyList() else List(d.readUnsignedByte().also{require(it<=MAX_PAIRS)}){
                    PhotoPair(d.measurement(),d.measurement(),ViewPose(d.readFloat(),d.readFloat()))
                }
                val plans=if(version<7)RolePlans() else {
                    val state=d.readUnsignedByte().also{require(it in 0..2)}
                    val stored=if(state==0)null else d.plan(version)
                    val favorites=List(d.readUnsignedByte().also{require(it<=RolePlans.LIMIT)}){d.plan(version)}
                    val others=if(version<9)emptyList() else
                        List(d.readUnsignedByte().also{require(it<PlanStyle.entries.size)}){d.plan(version)}
                    RolePlans(stored,favorites,state==1,others)
                }
                Role(id,name,cover,photos,targets,pairs,plans)
            }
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
    private lateinit var previews:File
    private fun picture(id:UUID)=AtomicFile(File(previews,id.toString()))
    @Volatile var book:Catalog?=null
        private set
    var failed=false
        private set
    @Synchronized internal fun key(create:Boolean,alias:String=ALIAS):SecretKey{
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        check(create)
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }
    private fun read():Catalog {
        if(!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists())return Catalog()
        return RoleCodec.decode(decrypt(file))
    }
    internal fun decrypt(source:AtomicFile,secret:SecretKey=key(false)):ByteArray {
        val bytes=source.readFully()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,secret,GCMParameterSpec(128,bytes,0,12))
        return cipher.doFinal(bytes,12,bytes.size-12)
    }
    internal fun encrypt(file:AtomicFile,plain:ByteArray,secret:SecretKey){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,secret)
        val data=cipher.doFinal(plain)
        val out=file.startWrite()
        try{
            out.write(cipher.iv);out.write(data);file.finishWrite(out)
        }catch(e:Throwable){file.failWrite(out);throw e}
    }
    // A missing image must never disable recognition. Keep JPEGs out of the
    // hot catalog and decode just the requested reference on the I/O thread.
    internal fun readPreview(info:PhotoInfo):android.graphics.Bitmap? {
        val bytes=decrypt(picture(info.id))
        return android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)
    }
    fun preview(info:PhotoInfo,done:(android.graphics.Bitmap?)->Unit){
        io.execute{
            val bitmap=runCatching{readPreview(info)}.getOrNull()
            main.post{done(bitmap)}
        }
    }
    private fun prune(book:Catalog){
        val keep=book.pictures.mapTo(hashSetOf()){it.toString()}
        previews.listFiles()?.forEach{
            if(it.name.removeSuffix(".bak").removeSuffix(".new") !in keep)it.delete()
        }
    }
    private fun write(base:Catalog?,next:Catalog,images:Map<UUID,ByteArray>){
        require(next.pictures-(base?.pictures?:emptySet())==images.keys)
        val secret=key(true)
        // Publish the index last. On failure the old catalog still owns all
        // its files. Successful loads also reclaim interrupted writes.
        try{
            for((id,bytes) in images)encrypt(picture(id),bytes,secret)
            encrypt(file,RoleCodec.encode(next),secret)
        }catch(e:Exception){
            images.keys.forEach{picture(it).delete()}
            throw e
        }
        if(base==null || base.pictures.any{it !in next.pictures})ScanHistory.clear(file.baseFile.parentFile!!)
        if(base==null || base.pictures!=next.pictures)runCatching{prune(next)}
    }
    fun watch(ctx:Context,listener:()->Unit){
        listeners.add(listener)
        if(!::file.isInitialized){
            previews=File(ctx.noBackupFilesDir,"role-previews")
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
            if(next!=null)runCatching{prune(next)}
            main.post{publish(next)}
        }
    }
    // Serialize concurrent activity instances too. Never let an obsolete
    // gallery selection resurrect a role that has since been deleted.
    private var saving=false
    fun update(base:Catalog?,next:Catalog,images:Map<UUID,ByteArray> = emptyMap(),done:(Boolean)->Unit){
        if(saving || base!==book || (base==null && !failed)){done(false);return}
        saving=true
        io.execute {
            val ok=runCatching{write(base,next,images)}.isSuccess
            main.post{
                saving=false
                if(ok)publish(next)
                done(ok)
            }
        }
    }
}
