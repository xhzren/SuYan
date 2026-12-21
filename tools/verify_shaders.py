import os,ctypes as c, glob, re, pathlib
os.environ['EGL_PLATFORM']='surfaceless'
os.environ['LIBGL_ALWAYS_SOFTWARE']='1'
eg=c.CDLL('libEGL.so.1')
ptr,integer,s=c.c_void_p,c.c_int,c.c_char_p
def egl(name,rt,*args):
 f=getattr(eg,'egl'+name); f.restype=rt;f.argtypes=args
 return f
def ia(*args): return (integer*len(args))(*args)
display=egl('GetDisplay',ptr,ptr)(None)
assert egl('Initialize',integer,ptr,ptr,ptr)(display,None,None)
assert egl('BindAPI',integer,integer)(0x30A0)
cfg=ptr();n=integer()
assert egl('ChooseConfig',integer,ptr,ptr,ptr,integer,ptr)(display,ia(0x3033,1,0x3040,64,0x3038),c.byref(cfg),1,c.byref(n)) and n.value
ctx=egl('CreateContext',ptr,ptr,ptr,ptr,ptr)(display,cfg,None,ia(0x3098,3,0x3038))
assert ctx and egl('MakeCurrent',integer,ptr,ptr,ptr,ptr)(display,None,None,ctx)
def gl(name,rt,*args):
 return c.CFUNCTYPE(rt,*args)(egl('GetProcAddress',ptr,s)(('gl'+name).encode()))
print(*[gl('GetString',s,integer)(i).decode() for i in [7937,7938]])
def check(o,link):
 mode='Program' if link else 'Shader'
 status=integer()
 gl('Get'+mode+'iv',None,integer,integer,ptr)(o,0x8B82 if link else 0x8B81,c.byref(status))
 buf=c.create_string_buffer(4096)
 gl('Get'+mode+'InfoLog',None,integer,integer,ptr,ptr)(o,4096,None,buf)
 if buf.value:print(buf.value.decode())
 assert status.value
def compile(code,vert):
 st=0x8B31 if vert else 0x8B30
 o=gl('CreateShader',integer,integer)(st)
 gl('ShaderSource',None,integer,integer,ptr,ptr)(o,1,c.byref(s(code.encode())),None)
 gl('CompileShader',None,integer)(o);check(o,False)
 return o
def link(v,f):
 p=gl('CreateProgram',integer)()
 for o in (v,f): gl('AttachShader',None,integer,integer)(p,o)
 gl('LinkProgram',None,integer)(p);check(p,True)
 return p
folder=pathlib.Path(__file__).resolve().parents[1]/'app/src/main/assets/glsl'
def vertex(name):
 return {"MASK_FRAG":"MASK_VERT.vert","DEBUG":"DEBUG.vert"}.get(name,"FULLSCREEN_VERT.vert")
for path in sorted(folder.glob('*.frag')):
 v=vertex(path.stem)
 link(compile((folder/v).read_text(),True),compile(path.read_text(),False))
 print('OK',v,path.name)
