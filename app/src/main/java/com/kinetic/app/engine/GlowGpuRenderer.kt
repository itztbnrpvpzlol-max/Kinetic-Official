package com.kinetic.app.engine

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * Kinetic-owned GLES 3.0 Glow pipeline. Uses a floating-point RGBA16F render
 * target throughout extraction, blur and compositing; values above 1.0 are
 * never clamped between passes. A CPU renderer is retained only as a device
 * compatibility fallback.
 */
internal object GlowGpuRenderer {
    private const val EGL_CONTEXT_CLIENT_VERSION = 0x3098
    private const val GL_HALF_FLOAT = 0x140B
    private const val GL_RGBA16F = 0x881A
    private const val GL_RGBA32F = 0x8814
    private const val VERTEX = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec2 position;
        layout(location=1) in vec2 uvIn;
        out vec2 uv;
        void main(){ uv=uvIn; gl_Position=vec4(position,0.0,1.0); }
    """
    private const val FRAGMENT = """
        #version 300 es
        precision highp float;
        in vec2 uv;
        out vec4 fragColor;
        uniform sampler2D image;
        uniform sampler2D originalImage;
        uniform sampler2D wideImage;
        uniform vec2 texel;
        uniform int passType;
        uniform int srgbInput;
        uniform int basedOnAlpha;
        uniform int horizontal;
        uniform float threshold;
        uniform float radius;
        uniform float intensity;
        uniform int colorMode;
        uniform int looping;
        uniform float loops;
        uniform float phase;
        uniform float midpoint;
        uniform vec3 colorA;
        uniform vec3 colorB;
        uniform int compositeMode;
        uniform int blendMode;
        float lum(vec3 c){ return dot(c,vec3(0.2126,0.7152,0.0722)); }
        vec3 toLinear(vec3 c){
            vec3 lo=c/12.92;
            vec3 hi=pow(max((c+0.055)/1.055,vec3(0.0)),vec3(2.4));
            return mix(hi,lo,lessThanEqual(c,vec3(0.04045)));
        }
        vec3 toSrgb(vec3 c){
            vec3 lo=c*12.92;
            vec3 hi=1.055*pow(max(c,vec3(0.0)),vec3(1.0/2.4))-0.055;
            return mix(hi,lo,lessThanEqual(c,vec3(0.0031308)));
        }
        float remap(float t){
            if(looping!=0){
                float q=t*loops+phase;
                float f=fract(q);
                if(looping==1)t=f;
                else if(looping==2)t=1.0-f;
                else if(looping==3)t=1.0-abs(2.0*f-1.0);
                else if(looping==4)t=abs(2.0*f-1.0);
            }
            float u=t<midpoint?0.5*t/midpoint:0.5+0.5*(t-midpoint)/(1.0-midpoint);
            return u;
        }
        float sat(vec3 c){return max(max(c.r,c.g),c.b)-min(min(c.r,c.g),c.b);}
        float lumH(vec3 c){return dot(c,vec3(0.3,0.59,0.11));}
        vec3 clipColor(vec3 c){
            float l=lumH(c), n=min(min(c.r,c.g),c.b), x=max(max(c.r,c.g),c.b);
            if(n<0.0)c=l+(c-l)*l/(l-n);
            if(x>1.0)c=l+(c-l)*(1.0-l)/(x-l);
            return c;
        }
        vec3 setLum(vec3 c,float l){return clipColor(c+(l-lumH(c)));}
        vec3 setSat(vec3 c,float s){
            float mn=min(min(c.r,c.g),c.b), mx=max(max(c.r,c.g),c.b);
            if(mx<=mn)return vec3(0.0);
            vec3 o=(c-mn)*(s/(mx-mn)); return o;
        }
        vec3 blend(vec3 b,vec3 g){
            vec3 r=g;
            if(blendMode==0)return b;
            if(blendMode==1||blendMode==2||blendMode==3)return g;
            if(blendMode==4)return min(b,g);
            if(blendMode==9)return lumH(b)<=lumH(g)?b:g;
            if(blendMode==5)return b*g;
            if(blendMode==6||blendMode==7)return 1.0-min(vec3(1.0),(1.0-b)/max(g,vec3(0.00001)));
            if(blendMode==8)return max(vec3(0.0),b+g-1.0);
            if(blendMode==10||blendMode==15||blendMode==37||blendMode==38)return b+g;
            if(blendMode==11)return max(b,g);
            if(blendMode==16)return lumH(b)>=lumH(g)?b:g;
            if(blendMode==12)return 1.0-(1.0-b)*(1.0-g);
            if(blendMode==13||blendMode==14)return min(vec3(1.0),b/max(vec3(0.00001),1.0-g));
            if(blendMode==17)return mix(2.0*b*g,1.0-2.0*(1.0-b)*(1.0-g),step(vec3(0.5),b));
            if(blendMode==18)return mix(2.0*b*g,1.0-2.0*(1.0-b)*(1.0-g),step(vec3(0.5),g));
            if(blendMode==19)return mix(2.0*b*g,1.0-2.0*(1.0-b)*(1.0-g),step(vec3(0.5),g));
            if(blendMode==20)return clamp(b+2.0*g-1.0,0.0,1.0);
            if(blendMode==21){ vec3 lo=1.0-min(vec3(1.0),(1.0-b)/max(2.0*g,vec3(0.00001))); vec3 hi=min(vec3(1.0),b/max(vec3(0.00001),1.0-2.0*(g-0.5))); return mix(lo,hi,step(vec3(0.5),g)); }
            if(blendMode==22)return step(vec3(1.0),b+g);
            if(blendMode==23)return step(vec3(0.5),mix(2.0*b*g,1.0-2.0*(1.0-b)*(1.0-g),step(vec3(0.5),g)));
            if(blendMode==24)return abs(b-g);
            if(blendMode==25)return b+g-2.0*b*g;
            if(blendMode==26)return b+g-2.0*b*g;
            if(blendMode==27)return max(vec3(0.0),b-g);
            if(blendMode==28)return b/max(g,vec3(0.00001));
            if(blendMode==29)return setLum(setSat(g,sat(b)),lumH(b));
            if(blendMode==30)return setLum(setSat(b,sat(g)),lumH(b));
            if(blendMode==31)return setLum(g,lumH(b));
            if(blendMode==32)return setLum(b,lumH(g));
            return b+g;
        }
        void main(){
            vec4 src=texture(image,uv);
            if(passType==0){
                float a=src.a;
                vec3 straight=a>0.00001?src.rgb/a:vec3(0.0);
                vec3 linearRgb=srgbInput==1?toLinear(straight):straight;
                float v=basedOnAlpha==1?a:max(max(linearRgb.r,linearRgb.g),linearRgb.b);
                float knee=0.12;
                float m=threshold<=0.0?1.0:(threshold>=1.0?step(0.999,v):smoothstep(threshold-knee*0.5,threshold+knee*0.5,v));
                fragColor=vec4(linearRgb*m*a,m*a);
                return;
            }
            if(passType==1||passType==2){
                vec2 axis=horizontal==1?vec2(texel.x,0.0):vec2(0.0,texel.y);
                float sigma=max(radius,0.001);
                vec4 sum=vec4(0.0); float total=0.0;
                // 13-tap normalized Gaussian. The former 33 taps ran four
                // full-resolution passes per frame and overwhelmed mobile GPUs.
                // Equal 3-sigma coverage with fewer samples keeps the halo broad.
                for(int i=-6;i<=6;i++){
                    float x=float(i)*max(sigma/2.0,0.5);
                    float weight=exp(-(x*x)/(2.0*sigma*sigma));
                    sum+=texture(image,uv+axis*x)*weight; total+=weight;
                }
                fragColor=sum/max(total,0.00001);
                return;
            }
            vec4 wide=texture(wideImage,uv);
            // Deep Glow: accumulate a tight luminous core and a much broader
            // atmospheric bloom in HDR space, then tone-map only after addition.
            // The tight layer keeps the source visibly illuminated; the wide
            // layer supplies the deep falloff instead of a hard blurred outline.
            vec3 glowHdr=(src.rgb*1.85+wide.rgb*3.25)*intensity;
            float core=clamp(src.a*1.65,0.0,1.0);
            float glowA=clamp((src.a*1.55+wide.a*2.45)*intensity*1.35,0.0,1.0);
            if(colorMode==1){
                float t=clamp(lum(glowHdr),0.0,1.0);
                float u=remap(t);
                vec3 ca=srgbInput==1?toLinear(colorA):colorA;
                vec3 cb=srgbInput==1?toLinear(colorB):colorB;
                glowHdr=mix(cb,ca,u)*max(lum(glowHdr),0.12);
            }
            // Exposure + filmic shoulder retain saturated fringes while allowing
            // the center to approach white without clipping the whole halo.
            glowHdr*=2.3;
            vec3 glow=1.0-exp(-max(glowHdr,vec3(0.0))*1.25);
            float glowLuma=lum(glow);
            glow=mix(vec3(glowLuma),glow,1.28);
            glow=clamp(glow,0.0,1.0);
            glow=mix(glow,vec3(1.0),core*0.42);
            vec4 original=texture(originalImage,uv);
            vec3 originalStraight=original.a>0.00001?original.rgb/original.a:vec3(0.0);
            if(srgbInput==1)originalStraight=toLinear(originalStraight);
            vec3 result=blend(originalStraight,glow);
            float baseLuma=lum(originalStraight);
            if(blendMode==33)glowA*=original.a;
            if(blendMode==34)glowA*=baseLuma;
            if(blendMode==35)glowA*=1.0-original.a;
            if(blendMode==36)glowA*=1.0-baseLuma;
            if(blendMode==2||blendMode==3){
                float n=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233)))*43758.5453);
                float coverage=blendMode==2?step(0.5,n):step(0.5,fract(n*17.0));
                glowA*=coverage;
            }
            if(blendMode==37)glowA=min(1.0,original.a+glowA);
            if(blendMode==38)result=glow*original.rgb;
            if(compositeMode==2){ vec3 only=srgbInput==1?toSrgb(glow):glow; fragColor=vec4(only*glowA,glowA); return; }
            if(compositeMode==0){
                // Deep Glow / On Top: explicitly illuminate the source pixels.
                // The previous path only mixed a blurred glow layer over the
                // source, so opaque text stayed visually flat while the halo
                // appeared mostly outside/behind it. Build a separate luminous
                // core from the original layer and the extracted emission.
                float innerMix=clamp(0.30+intensity*0.12,0.30,0.72);
                vec3 innerLit=mix(originalStraight,glow,innerMix);
                innerLit=mix(innerLit,vec3(1.0),clamp(core*0.78,0.0,0.86));
                // Preserve the original alpha inside the layer; only the
                // uncovered pixels receive the expanded outer halo.
                float a=original.a+glowA*(1.0-original.a);
                vec3 p=innerLit*original.a+glow*glowA*(1.0-original.a);
                vec3 straight=a>0.0?p/a:vec3(0.0);
                if(srgbInput==1)straight=toSrgb(straight);
                fragColor=vec4(straight*a,a);
            }else{
                // Behind: retain the original glyphs and place glow only in
                // transparent pixels around their silhouette.
                float a=original.a+glowA*(1.0-original.a);
                vec3 p=originalStraight*original.a+result*glowA*(1.0-original.a);
                vec3 straight=a>0.0?p/a:vec3(0.0);
                if(srgbInput==1)straight=toSrgb(straight);
                fragColor=vec4(straight*a,a);
            }
        }
    """

    private var display: android.opengl.EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: android.opengl.EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: android.opengl.EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var initialized = false
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,0f,0f, 1f,-1f,1f,0f, -1f,1f,0f,1f, 1f,1f,1f,1f)); position(0)
    }

    @Synchronized private fun init(): Boolean {
        if(initialized)return true
        return try {
            display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display!=EGL14.EGL_NO_DISPLAY)
            val versions=IntArray(2); check(EGL14.eglInitialize(display,versions,0,versions,1))
            val attrs=intArrayOf(EGL14.EGL_RENDERABLE_TYPE,0x0040,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_NONE)
            val configs=arrayOfNulls<android.opengl.EGLConfig>(1); val count=IntArray(1)
            check(EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0)&&count[0]>0)
            val ctxAttrs=intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE)
            context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,ctxAttrs,0)
            val surfAttrs=intArrayOf(EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE)
            surface=EGL14.eglCreatePbufferSurface(display,configs[0],surfAttrs,0)
            check(context!=EGL14.EGL_NO_CONTEXT&&surface!=EGL14.EGL_NO_SURFACE)
            check(EGL14.eglMakeCurrent(display,surface,surface,context))
            val vs=compile(GLES30.GL_VERTEX_SHADER,VERTEX); val fs=compile(GLES30.GL_FRAGMENT_SHADER,FRAGMENT)
            program=GLES30.glCreateProgram().also { GLES30.glAttachShader(it,vs); GLES30.glAttachShader(it,fs); GLES30.glLinkProgram(it) }
            val status=IntArray(1); GLES30.glGetProgramiv(program,GLES30.GL_LINK_STATUS,status,0); check(status[0]==1)
            initialized=true; true
        }catch(_:Throwable){ release(); false }
    }
    private fun compile(type:Int,source:String):Int {
        val id=GLES30.glCreateShader(type); GLES30.glShaderSource(id,source); GLES30.glCompileShader(id)
        val ok=IntArray(1); GLES30.glGetShaderiv(id,GLES30.GL_COMPILE_STATUS,ok,0); check(ok[0]==1); return id
    }
    @Synchronized private fun release(){
        if(display!=EGL14.EGL_NO_DISPLAY){ EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            if(surface!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,surface)
            if(context!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,context)
            EGL14.eglTerminate(display) }
        display=EGL14.EGL_NO_DISPLAY;context=EGL14.EGL_NO_CONTEXT;surface=EGL14.EGL_NO_SURFACE;program=0;initialized=false
    }

    /** GPU render entry point. Returns RGBA_F16 when the source is F16, otherwise RGBA_8888. */
    @Synchronized fun render(source:Bitmap, threshold:Float, radius:Float, intensity:Float,
        basedOnAlpha:Boolean, horizontalOnly:Boolean, verticalOnly:Boolean, colorMode:Int,
        colorA:FloatArray,colorB:FloatArray,looping:Int,loops:Float,phaseDegrees:Float,midpoint:Float,
        composite:Int,operation:Int):Bitmap? {
        if(source.isRecycled||!init())return null
        var allocatedTextures = IntArray(0)
        var allocatedFramebuffers = IntArray(0)
        return try {
            check(EGL14.eglMakeCurrent(display,surface,surface,context))
            val w=source.width; val h=source.height
            val floatSource=source.config==Bitmap.Config.RGBA_F16
            val tex=IntArray(6).also { allocatedTextures = it }
            val fbo=IntArray(5).also { allocatedFramebuffers = it }
            GLES30.glGenTextures(6,tex,0); GLES30.glGenFramebuffers(5,fbo,0)
            fun texture(id:Int,internal:Int,type:Int,data:java.nio.Buffer?){
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,id)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MIN_FILTER,GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MAG_FILTER,GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_S,GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_T,GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D,0,internal,w,h,0,GLES30.GL_RGBA,type,data)
            }
            val srcBuffer=if(floatSource)ByteBuffer.allocateDirect(w*h*8).order(ByteOrder.nativeOrder()).also{source.copyPixelsToBuffer(it);it.position(0)}
                else ByteBuffer.allocateDirect(w*h*4).order(ByteOrder.nativeOrder()).also{buf->
                    val px=IntArray(w*h);source.getPixels(px,0,w,0,0,w,h)
                    for(c in px){buf.put(((c shr 16)and 255).toByte());buf.put(((c shr 8)and 255).toByte());buf.put((c and 255).toByte());buf.put((c ushr 24).toByte())};buf.position(0)
                }
            texture(tex[0],if(floatSource)GL_RGBA16F else GLES30.GL_RGBA8,if(floatSource)GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE,srcBuffer)
            val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty()
            val float32Targets = extensions.contains("GL_EXT_color_buffer_float")
            val halfFloatTargets = float32Targets || extensions.contains("GL_EXT_color_buffer_half_float")
            // Do not assume RGBA16F is color-renderable merely because GLES3 can
            // allocate it as a texture. PowerVR devices may expose GLES3 while
            // lacking the half-float color-buffer extension. RGBA8 is the safe GPU
            // fallback; it still renders the effect instead of failing every FBO.
            val workFormat = when {
                float32Targets -> GL_RGBA32F
                halfFloatTargets -> GL_RGBA16F
                else -> GLES30.GL_RGBA8
            }
            val workType = when {
                float32Targets -> GLES30.GL_FLOAT
                halfFloatTargets -> GL_HALF_FLOAT
                else -> GLES30.GL_UNSIGNED_BYTE
            }
            for(i in 1..5)texture(tex[i],workFormat,workType,null)
            for(i in 0..4){GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,fbo[i]);GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER,GLES30.GL_COLOR_ATTACHMENT0,GLES30.GL_TEXTURE_2D,tex[i+1],0);check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)==GLES30.GL_FRAMEBUFFER_COMPLETE)}
            GLES30.glViewport(0,0,w,h);GLES30.glUseProgram(program)
            val pos=GLES30.glGetAttribLocation(program,"position");val uv=GLES30.glGetAttribLocation(program,"uvIn")
            quad.position(0);GLES30.glEnableVertexAttribArray(pos);GLES30.glVertexAttribPointer(pos,2,GLES30.GL_FLOAT,false,16,quad)
            quad.position(2);GLES30.glEnableVertexAttribArray(uv);GLES30.glVertexAttribPointer(uv,2,GLES30.GL_FLOAT,false,16,quad)
            fun uni1(name:String,v:Int)=GLES30.glUniform1i(GLES30.glGetUniformLocation(program,name),v)
            fun unif(name:String,v:Float)=GLES30.glUniform1f(GLES30.glGetUniformLocation(program,name),v)
            fun univ3(name:String,v:FloatArray)=GLES30.glUniform3f(GLES30.glGetUniformLocation(program,name),v[0],v[1],v[2])
            fun draw(input:Int,target:Int,pass:Int,axis:Int,sigma:Float=radius){
                unif("radius",sigma)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,if(target<0)0 else fbo[target])
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,tex[input])
                uni1("image",0);uni1("passType",pass);uni1("horizontal",axis)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP,0,4)
            }
            GLES30.glUniform2f(GLES30.glGetUniformLocation(program,"texel"),1f/w,1f/h)
            uni1("basedOnAlpha",if(basedOnAlpha)1 else 0)
            uni1("srgbInput",if(source.colorSpace?.isSrgb == true)1 else 0)
            unif("threshold",threshold/100f)
            unif("radius",max(0.0f,radius))
            unif("intensity",intensity);uni1("colorMode",colorMode);uni1("looping",looping)
            unif("loops",loops);unif("phase",phaseDegrees/360f);unif("midpoint",midpoint/100f)
            univ3("colorA",colorA);univ3("colorB",colorB);uni1("compositeMode",composite);uni1("blendMode",operation)
            draw(0,0,0,1)
            // Two independent blur scales create a luminous core and broad outer bloom.
            val tightH=if(!verticalOnly){draw(1,1,1,1,radius*0.55f);2}else 1
            val tightV=if(!horizontalOnly){draw(tightH,2,1,0,radius*0.55f);3}else tightH
            val wideH=if(!verticalOnly){draw(1,3,1,1,radius*1.55f);4}else 1
            val wideV=if(!horizontalOnly){draw(wideH,4,1,0,radius*1.55f);5}else wideH
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,fbo[0])
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,tex[0])
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,tex[tightV])
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,tex[wideV])
            uni1("originalImage",0);uni1("image",1);uni1("wideImage",2);uni1("passType",3)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP,0,4)
            // Read back using a type supported by the selected color attachment.
            // RGBA8 attachments cannot be read as HALF_FLOAT on every GLES driver.
            val floatReadback = workFormat != GLES30.GL_RGBA8
            val rowBytes = w * if (floatReadback) 8 else 4
            val bytesPerPixel = if (floatReadback) 8 else 4
            val bytes = ByteBuffer.allocateDirect(h * rowBytes).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0,0,w,h,GLES30.GL_RGBA,if(floatReadback) GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE,bytes)
            val flipped = ByteBuffer.allocateDirect(h * rowBytes).order(ByteOrder.nativeOrder())
            val row = ByteArray(rowBytes)
            for(y in h-1 downTo 0){
                bytes.position(y*rowBytes);bytes.get(row)
                flipped.put(row)
            }
            flipped.position(0)
            val result = if (floatReadback && floatSource) {
                Bitmap.createBitmap(w,h,Bitmap.Config.RGBA_F16).also { it.copyPixelsFromBuffer(flipped) }
            } else {
                val rgba = ByteArray(w*h*4)
                flipped.get(rgba)
                val pixels = IntArray(w*h)
                for(i in pixels.indices){
                    val o=i*4
                    val r=rgba[o].toInt() and 255
                    val g=rgba[o+1].toInt() and 255
                    val b=rgba[o+2].toInt() and 255
                    val a=rgba[o+3].toInt() and 255
                    pixels[i]=(a shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
            }

            // A failed/unsupported readback must never replace a visible source
            // frame with a fully transparent bitmap. Returning null activates the
            // independent CPU Glow implementation in KineticCustomEffects.
            if (!floatSource) {
                val sourcePixels = IntArray(w * h)
                val resultPixels = IntArray(w * h)
                source.getPixels(sourcePixels, 0, w, 0, 0, w, h)
                result.getPixels(resultPixels, 0, w, 0, 0, w, h)
                var sourceCoverage = 0
                var resultCoverage = 0
                for (i in sourcePixels.indices) {
                    if ((sourcePixels[i] ushr 24) != 0) sourceCoverage++
                    if ((resultPixels[i] ushr 24) != 0) resultCoverage++
                }
                if (sourceCoverage > 0 && resultCoverage == 0) {
                    result.recycle()
                    throw IllegalStateException("Glow GPU readback returned a fully transparent frame")
                }
            }
            GLES30.glDeleteFramebuffers(5,fbo,0);GLES30.glDeleteTextures(6,tex,0)
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            result
        }catch(_:Throwable){
            runCatching {
                if(display!=EGL14.EGL_NO_DISPLAY && context!=EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglMakeCurrent(display,surface,surface,context)
                    if(allocatedFramebuffers.isNotEmpty())GLES30.glDeleteFramebuffers(allocatedFramebuffers.size,allocatedFramebuffers,0)
                    if(allocatedTextures.isNotEmpty())GLES30.glDeleteTextures(allocatedTextures.size,allocatedTextures,0)
                    EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
                }
            }
            null
        }
    }
}