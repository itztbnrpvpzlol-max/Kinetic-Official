package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetic.app.data.AdminApi
import com.kinetic.app.data.AdminUser
import com.kinetic.app.data.AdminRole
import com.kinetic.app.data.AdminPost

@Composable
fun AdminPanelScreen(token:String,onClose:()->Unit){
    val api=remember{AdminApi()}
    var query by remember{mutableStateOf("")}
    var users by remember{mutableStateOf<List<AdminUser>>(emptyList())}
    var selected by remember{mutableStateOf<AdminUser?>(null)}
    var detail by remember{mutableStateOf<String?>(null)}
    var password by remember{mutableStateOf("")}
    var passwordDialog by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf<String?>(null)}
    var projectIds by remember{mutableStateOf<List<String>>(emptyList())}
    var roles by remember{mutableStateOf<List<AdminRole>>(emptyList())}
    var roleDialog by remember{mutableStateOf(false)}
    var roleName by remember{mutableStateOf("")}
    val permissionOptions = listOf("users.read","users.ban","users.suspend","users.signout","users.password","roles.manage","badges.manage","projects.read","projects.block","posts.moderate","renders.manage")
    var selectedPermissions by remember{mutableStateOf(setOf<String>())}
    var moderating by remember{mutableStateOf(false)}
    var adminPosts by remember{mutableStateOf<List<AdminPost>>(emptyList())}
    fun load(){
        busy=true
        Thread{val result=runCatching{api.users(token,query)};android.os.Handler(android.os.Looper.getMainLooper()).post{busy=false;users=result.getOrDefault(emptyList());message=result.exceptionOrNull()?.message}}.apply{name="KineticAdminUsers";start()}
    }
    fun loadDetail(u:AdminUser){
        Thread{val d=runCatching{api.detail(token,u.id)};android.os.Handler(android.os.Looper.getMainLooper()).post{
            detail=d.getOrNull()?.let{projectIds=it.projectIds;listOf("Name: "+it.displayName,"Username: @"+it.username,it.email,"IP: "+it.ip,"Posts: "+it.postsCount,"Followers: "+it.followersCount,"Following: "+it.followingCount,"Roles: "+it.roles.joinToString(),"Badges: "+it.badges.joinToString(),"Projects: "+it.projects.joinToString(),"Recent posts: "+it.posts.joinToString("\n")).joinToString("\n")} ?: d.exceptionOrNull()?.message
        }}.apply{name="KineticAdminDetail";start()}
    }
    fun loadPosts(){busy=true;Thread{val r=runCatching{api.posts(token)};android.os.Handler(android.os.Looper.getMainLooper()).post{busy=false;adminPosts=r.getOrDefault(emptyList());message=r.exceptionOrNull()?.message}}.apply{name="KineticAdminPosts";start()}}
    fun runAction(path:String,body:org.json.JSONObject=org.json.JSONObject()){
        if(busy)return;busy=true
        Thread{val result=runCatching{api.action(token,path,body)};android.os.Handler(android.os.Looper.getMainLooper()).post{
            busy=false;message=result.fold({"Action completed."},{it.message})
            selected?.let{loadDetail(it)}
        }}.apply{name="KineticAdminAction";start()}
    }
    LaunchedEffect(Unit){load();Thread{val r=runCatching{api.roles(token)};android.os.Handler(android.os.Looper.getMainLooper()).post{roles=r.getOrDefault(emptyList())}}.apply{name="KineticAdminRoles";start()}}
    Column(Modifier.fillMaxSize().background(Color(0xFF101010)).statusBarsPadding().padding(horizontal=16.dp)){
        Row(Modifier.fillMaxWidth().height(60.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Text("Admin panel",color=Color.White,fontSize=21.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            Text("Posts",color=Color(0xFF1686FF),modifier=Modifier.clickable{moderating=true;selected=null;loadPosts()}.padding(8.dp))
            Text("Create role",color=Color(0xFF1686FF),modifier=Modifier.clickable{roleDialog=true}.padding(8.dp))
            Text("Close",color=Color(0xFF1686FF),modifier=Modifier.clickable(onClick=onClose).padding(8.dp))
        }
        OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("Search users by username or email")})
        Button(onClick={::load},modifier=Modifier.fillMaxWidth().padding(top=6.dp),enabled=!busy){Text(if(busy)"Loading..." else "Search users")}
        message?.let{Text(it,color=Color(0xFF55A8FF),fontSize=12.sp,modifier=Modifier.padding(vertical=6.dp))}
        if(moderating){
            Text("‹ Back to users",color=Color(0xFF1686FF),modifier=Modifier.clickable{moderating=false}.padding(vertical=10.dp))
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=24.dp)){
                items(adminPosts,key={it.id}){post->
                    Column(Modifier.fillMaxWidth().padding(vertical=5.dp).background(Color(0xFF1D1D1D),RoundedCornerShape(12.dp)).padding(14.dp)){
                        Text("@"+post.username+" · "+post.type,color=Color.White,fontWeight=FontWeight.Bold)
                        Text(post.body,color=Color.LightGray,fontSize=13.sp)
                        Text("Block post",color=Color(0xFFE36A6A),modifier=Modifier.clickable{runAction("/v1/admin/posts/"+post.id+"/block")}.padding(top=8.dp))
                    }
                }
            }
        }else if(selected==null){
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=24.dp)){
                items(users,key={it.id}){u->
                    Column(Modifier.fillMaxWidth().padding(vertical=5.dp).background(Color(0xFF1D1D1D),RoundedCornerShape(12.dp)).clickable{selected=u;loadDetail(u)}.padding(14.dp)){
                        Text("@"+u.username,color=Color.White,fontWeight=FontWeight.Bold)
                        Text(u.email,color=Color.LightGray,fontSize=12.sp)
                        Text(u.posts.toString()+" posts · "+u.followers+" followers · "+u.projects+" projects",color=Color.Gray,fontSize=12.sp)
                    }
                }
            }
        }else{
            Text("‹ Back to users",color=Color(0xFF1686FF),modifier=Modifier.clickable{selected=null;detail=null}.padding(vertical=10.dp))
            Text("@"+selected!!.username,color=Color.White,fontSize=20.sp,fontWeight=FontWeight.Bold)
            detail?.let{Text(it,color=Color.LightGray,fontSize=12.sp,modifier=Modifier.padding(vertical=12.dp))}
            LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=18.dp)){
                item{
                    Text("Account actions",color=Color.White,fontWeight=FontWeight.Bold)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(top=8.dp)){
                        Button(onClick={runAction("/v1/admin/users/"+selected!!.id+"/ban")},colors=ButtonDefaults.buttonColors(containerColor=Color(0xFFB3261E))){Text("Ban")}
                        OutlinedButton(onClick={runAction("/v1/admin/users/"+selected!!.id+"/unban")}){Text("Unban")}
                        OutlinedButton(onClick={runAction("/v1/admin/users/"+selected!!.id+"/suspend",org.json.JSONObject().put("hours",24))}){Text("Suspend 24h")}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OutlinedButton(onClick={runAction("/v1/admin/users/"+selected!!.id+"/signout")}){Text("Force sign out")}
                        OutlinedButton(onClick={passwordDialog=true}){Text("Set password")}
                    }
                    Spacer(Modifier.height(16.dp));Text("Projects",color=Color.White,fontWeight=FontWeight.Bold)
                    projectIds.forEach { projectId ->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                            Text(projectId.take(8),color=Color.LightGray,modifier=Modifier.weight(1f))
                            Text("Block access",color=Color(0xFFE36A6A),modifier=Modifier.clickable{runAction("/v1/admin/projects/"+projectId+"/block",org.json.JSONObject().put("reason","Blocked by staff"))}.padding(8.dp))
                        }
                    }
                    Spacer(Modifier.height(16.dp));Text("Assign role",color=Color.White,fontWeight=FontWeight.Bold)
                    roles.forEach { role ->
                        Text("+ "+role.name,color=Color(0xFF1686FF),modifier=Modifier.clickable{runAction("/v1/admin/users/"+selected!!.id+"/roles/"+role.id)}.padding(vertical=7.dp))
                    }
                    Spacer(Modifier.height(16.dp));Text("Grant badge",color=Color.White,fontWeight=FontWeight.Bold)
                    listOf("verified","pro","admin","developer","owner").forEach{badge->
                        Text("+ "+badge,color=Color(0xFF1686FF),modifier=Modifier.clickable{runAction("/v1/admin/users/"+selected!!.id+"/badges/"+badge)}.padding(vertical=7.dp))
                    }
                }
            }
        }
    }
    if(roleDialog)AlertDialog(
        onDismissRequest={roleDialog=false},
        title={Text("Create role")},
        text={Column(Modifier.heightIn(max=360.dp)) { OutlinedTextField(roleName,{roleName=it},label={Text("Role name")},singleLine=true); Text("Permissions",color=Color.White,fontWeight=FontWeight.Bold,modifier=Modifier.padding(top=12.dp)); permissionOptions.forEach { permission -> Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) { Checkbox(checked=permission in selectedPermissions,onCheckedChange={checked->selectedPermissions=if(checked)selectedPermissions+permission else selectedPermissions-permission}); Text(permission,color=Color.LightGray,fontSize=12.sp) } } }},
        confirmButton={TextButton(onClick={
            val perms=org.json.JSONArray(selectedPermissions.toList())
            Thread{val result=runCatching{api.action(token,"/v1/admin/roles",org.json.JSONObject().put("name",roleName).put("description","Custom staff role").put("permissions",perms))};val updated=runCatching{api.roles(token)};android.os.Handler(android.os.Looper.getMainLooper()).post{message=result.fold({"Role created."},{it.message});roles=updated.getOrDefault(roles);roleName="";selectedPermissions=emptySet();roleDialog=false}}.apply{name="KineticRoleCreate";start()}
        }){Text("Create")} },
        dismissButton={TextButton(onClick={roleDialog=false}){Text("Cancel")}}
    )
    if(passwordDialog)AlertDialog(
        onDismissRequest={passwordDialog=false},
        title={Text("Set user password")},
        text={OutlinedTextField(password,{password=it},label={Text("New password")},singleLine=true)},
        confirmButton={TextButton(onClick={if(password.length>=10){runAction("/v1/admin/users/"+selected!!.id+"/password",org.json.JSONObject().put("password",password));password="";passwordDialog=false}}){Text("Set password")}},
        dismissButton={TextButton(onClick={passwordDialog=false}){Text("Cancel")}}
    )
}
