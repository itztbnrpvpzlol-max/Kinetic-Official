package com.kinetic.app.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class AdminUser(val id:String,val username:String,val email:String,val displayName:String,val posts:Int,val followers:Int,val projects:Int,val ip:String)
data class AdminUserDetail(val id:String,val username:String,val email:String,val displayName:String,val ip:String,val roles:List<String>,val badges:List<String>,val projects:List<String>,val posts:List<String>)
class AdminApi {
    private fun call(method:String,path:String,token:String,body:JSONObject?=null):JSONObject {
        val c=URL(KineticApiConfig.BASE_URL.trimEnd('/')+path).openConnection() as HttpURLConnection
        try {
            c.requestMethod=method;c.connectTimeout=20000;c.readTimeout=30000
            c.setRequestProperty("Authorization","Bearer $token");c.setRequestProperty("Accept","application/json")
            if(body!=null){val b=body.toString().toByteArray();c.doOutput=true;c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(b.size);c.outputStream.use{it.write(b)}}
            val code=c.responseCode;val json=JSONObject((if(code in 200..299)c.inputStream else c.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty())
            if(code !in 200..299)error(json.optString("error").ifBlank{"Admin request failed ($code)."})
            return json
        }finally{c.disconnect()}
    }
    fun isAdmin(token:String):Boolean=runCatching{call("GET","/v1/admin/me",token).optBoolean("isAdmin")}.getOrDefault(false)
    fun users(token:String,q:String=""):List<AdminUser>{
        val a=call("GET","/v1/admin/users?q="+URLEncoder.encode(q,"UTF-8"),token).optJSONArray("users")?:return emptyList()
        return (0 until a.length()).map{val x=a.getJSONObject(it);AdminUser(x.optString("id"),x.optString("username"),x.optString("email"),x.optString("display_name"),x.optInt("posts"),x.optInt("followers"),x.optInt("projects"),x.optString("last_login_ip"))}
    }
    fun detail(token:String,id:String):AdminUserDetail {
        val j=call("GET","/v1/admin/users/$id",token);val u=j.getJSONObject("user")
        fun names(key:String,field:String):List<String>{val a=j.optJSONArray(key)?:return emptyList();return (0 until a.length()).map{a.getJSONObject(it).optString(field)}}
        return AdminUserDetail(u.optString("id"),u.optString("username"),u.optString("email"),u.optString("display_name"),u.optString("last_login_ip"),names("roles","name"),names("badges","name"),names("projects","name"),names("posts","body"))
    }
    fun action(token:String,path:String,body:JSONObject=JSONObject(),method:String="POST")=call(method,path,token,body)
    fun roles(token:String)=call("GET","/v1/admin/roles",token)
}
