package com.kinetic.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

data class CommunityPollOption(val id:String,val label:String,val votes:Int)
data class CommunityComment(val id:String,val username:String,val displayName:String,val body:String)
data class CommunityUser(val id:String,val username:String,val displayName:String,val statusMessage:String,val aboutMe:String,val avatarUrl:String?,val bannerUrl:String?,val posts:Int,val followers:Int,val following:Int,val badges:List<KineticBadge>)
data class CommunityAccount(val id:String,val username:String,val displayName:String,val avatarUrl:String?)

data class CommunityPost(
    val id: String, val type: String, val body: String, val mediaUrl: String?,
    val createdAt: String, val userId: String, val projectId: String?, val username: String,
    val displayName: String, val avatarUrl: String?, val likes: Int,
    val comments: Int, val reposts: Int, val pollOptions: List<CommunityPollOption> = emptyList(),
    val views: Int = 0, val liked: Boolean = false, val reposted: Boolean = false, val saved: Boolean = false,
    val voted: String? = null, val repostedby: String? = null
)
data class CommunityResponse<T>(val success: Boolean, val value: T? = null, val error: String? = null)

class CommunityApi {
    private fun call(method: String, path: String, token: String?, body: JSONObject? = null): JSONObject {
        val c = (URL(KineticApiConfig.BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection)
        try {
            c.requestMethod = method
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank()) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val json = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            if (code !in 200..299) throw IllegalStateException(json.optString("error").ifBlank { "Request failed ($code)." })
            return json
        } finally { c.disconnect() }
    }
    fun feed(): CommunityResponse<List<CommunityPost>> = try {
        val array = call("GET", "/v1/posts", null).optJSONArray("posts") ?: JSONArray()
        val posts = (0 until array.length()).map { i ->
            val p = array.getJSONObject(i)
            CommunityPost(p.optString("id"),p.optString("type"),p.optString("body"),
                p.optString("mediaUrl").takeIf { it.isNotBlank() && it != "null" },
                p.optString("createdAt"),p.optString("userId"),p.optString("projectId").takeIf { it.isNotBlank() && it != "null" },p.optString("username"),
                p.optString("displayName"),p.optString("avatarUrl").takeIf { it.isNotBlank() && it != "null" },
                p.optInt("likes"),p.optInt("comments"),p.optInt("reposts"),(p.optJSONArray("pollOptions") ?: JSONArray()).let { options -> (0 until options.length()).map { n -> options.getJSONObject(n).let { CommunityPollOption(it.optString("id"),it.optString("label"),it.optInt("votes")) } } })
        }
        CommunityResponse(true, posts)
    } catch(e: Exception) { CommunityResponse(false,error=e.message) }
    fun connections(userId:String,kind:String):CommunityResponse<List<CommunityAccount>> = try {
        val safe=if(kind=="followers")"followers" else "following"
        val a=call("GET","/v1/users/"+userId+"/"+safe,null).optJSONArray("users")?:JSONArray()
        CommunityResponse(true,(0 until a.length()).map{a.getJSONObject(it).let{u->CommunityAccount(u.optString("id"),u.optString("username"),u.optString("display_name"),u.optString("avatar_url").takeIf{v->v.isNotBlank()&&v!="null"})}})
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun user(username:String):CommunityResponse<CommunityUser> = try {
        val u=call("GET","/v1/users/"+java.net.URLEncoder.encode(username,"UTF-8"),null).getJSONObject("user")
        fun link(key:String)=u.optString(key).takeIf{it.isNotBlank()&&it!="null"}
        val list=u.optJSONArray("badges")?:JSONArray()
        CommunityResponse(true,CommunityUser(u.optString("id"),u.optString("username"),u.optString("displayName"),u.optString("statusMessage"),u.optString("aboutMe"),link("avatarUrl"),link("bannerUrl"),u.optInt("posts"),u.optInt("followers"),u.optInt("following"),(0 until list.length()).map{list.getJSONObject(it).let{b->KineticBadge(b.optString("id"),b.optString("name"),b.optString("assetUrl"))}}))
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun userPosts(username:String):CommunityResponse<List<CommunityPost>> = try {
        val array=call("GET","/v1/users/"+java.net.URLEncoder.encode(username,"UTF-8")+"/posts",null).optJSONArray("posts")?:JSONArray()
        val posts=(0 until array.length()).map{n->array.getJSONObject(n).let{p->
            CommunityPost(p.optString("id"),p.optString("type"),p.optString("body"),p.optString("mediaUrl").takeIf{it.isNotBlank()&&it!="null"},p.optString("createdAt"),p.optString("userId"),p.optString("projectId").takeIf{it.isNotBlank()&&it!="null"},p.optString("username"),p.optString("displayName"),p.optString("avatarUrl").takeIf{it.isNotBlank()&&it!="null"},p.optInt("likes"),p.optInt("comments"),p.optInt("reposts"),(p.optJSONArray("pollOptions")?:JSONArray()).let{opts->(0 until opts.length()).map{idx->opts.getJSONObject(idx).let{o->CommunityPollOption(o.optString("id"),o.optString("label"),o.optInt("votes"))}}})
        }}
        CommunityResponse(true,posts)
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun createTextPost(token: String, body: String): CommunityResponse<String> = try {
        CommunityResponse(true,call("POST","/v1/posts",token,JSONObject().put("type","text").put("body",body)).optString("id"))
    } catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun like(token: String, id: String, liked: Boolean): CommunityResponse<Boolean> = try {
        call(if(liked)"POST" else "DELETE","/v1/posts/$id/like",token); CommunityResponse(true,liked)
    } catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun comments(id:String):CommunityResponse<List<CommunityComment>> = try {
        val a=call("GET","/v1/posts/$id/comments",null).optJSONArray("comments")?:JSONArray()
        CommunityResponse(true,(0 until a.length()).map{a.getJSONObject(it).let{c->CommunityComment(c.optString("id"),c.optString("username"),c.optString("displayName"),c.optString("body"))}})
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun comment(token: String, id: String, body: String): CommunityResponse<Boolean> = try {
        call("POST","/v1/posts/$id/comments",token,JSONObject().put("body",body)); CommunityResponse(true,true)
    } catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun repost(token: String, id: String): CommunityResponse<Boolean> = try {
        call("POST","/v1/posts/$id/repost",token); CommunityResponse(true,true)
    } catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun follow(token: String, userId: String, follow: Boolean): CommunityResponse<Boolean> = try {
        call(if(follow)"POST" else "DELETE","/v1/users/$userId/follow",token); CommunityResponse(true,follow)
    } catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun uploadMedia(token: String, file: File, mime: String): CommunityResponse<Pair<String,String>> {
        var c: HttpURLConnection?=null
        return try {
            val boundary="Kinetic-"+java.util.UUID.randomUUID()
            c=(URL(KineticApiConfig.BASE_URL.trimEnd('/')+"/v1/posts/media").openConnection() as HttpURLConnection).apply {
                requestMethod="POST";connectTimeout=30000;readTimeout=180000;doOutput=true
                setRequestProperty("Authorization","Bearer $token")
                setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
            }
            c.outputStream.buffered().use { out ->
                out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"media\"; filename=\"${file.name.replace("\"","")}\"\r\nContent-Type: $mime\r\n\r\n").toByteArray())
                file.inputStream().buffered().use { it.copyTo(out) }
                out.write(("\r\n--$boundary--\r\n").toByteArray())
            }
            val code=c.responseCode
            val json=JSONObject((if(code in 200..299)c.inputStream else c.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty())
            if(code !in 200..299) CommunityResponse(false,error=json.optString("error"))
            else CommunityResponse(true,json.optString("mediaUrl") to json.optString("kind"))
        }catch(e:Exception){CommunityResponse(false,error=e.message)}
        finally{c?.disconnect()}
    }
    fun createPollPost(token:String,body:String,options:List<String>):CommunityResponse<String> = try {
        val array=JSONArray();options.forEach{array.put(it)}
        CommunityResponse(true,call("POST","/v1/posts",token,JSONObject().put("type","poll").put("body",body).put("options",array)).optString("id"))
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
    fun vote(token:String,postId:String,optionId:String):CommunityResponse<Boolean> = try {
        call("POST","/v1/polls/$postId/vote",token,JSONObject().put("optionId",optionId));CommunityResponse(true,true)
    }catch(e:Exception){CommunityResponse(false,error=e.message)}

    fun createProjectPost(token:String,projectId:String,body:String,mediaUrl:String?=null):CommunityResponse<String> = try {
        CommunityResponse(true,call("POST","/v1/posts",token,JSONObject().put("type","project").put("body",body).put("projectId",projectId).put("mediaUrl",mediaUrl?:"")).optString("id"))
    }catch(e:Exception){CommunityResponse(false,error=e.message)}

    fun downloadProjectPackage(token:String,postId:String,target:File):CommunityResponse<File> {
        var c:HttpURLConnection?=null
        return try {
            c=(URL(KineticApiConfig.BASE_URL.trimEnd('/')+"/v1/posts/"+postId+"/project").openConnection() as HttpURLConnection).apply {
                requestMethod="GET";connectTimeout=20000;readTimeout=180000
                setRequestProperty("Authorization","Bearer $token")
            }
            if(c.responseCode !in 200..299) error("Project download failed ("+c.responseCode+").")
            c.inputStream.use{input->target.outputStream().buffered().use{input.copyTo(it)}}
            CommunityResponse(true,target)
        }catch(e:Exception){target.delete();CommunityResponse(false,error=e.message)}
        finally{c?.disconnect()}
    }

    fun createMediaPost(token:String,type:String,body:String,mediaUrl:String):CommunityResponse<String> = try {
        CommunityResponse(true,call("POST","/v1/posts",token,JSONObject().put("type",type).put("body",body).put("mediaUrl",mediaUrl)).optString("id"))
    }catch(e:Exception){CommunityResponse(false,error=e.message)}
}
