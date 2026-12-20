"""Build an empty LiteRT graph for Framegen's v7s motion trunk. No learned parameters saved.
Maintainer tool only. pip install tflite flatbuffers numpy ai-edge-litert
See licenses/Framegen.txt and licenses/Framegen-weights.txt in app assets.
"""
import json, pathlib, flatbuffers as fb, tflite as t, numpy as np
D=pathlib.Path(__file__).resolve().parents[1]/'app/src/main/assets/motion'
meta=json.loads((D/'rt_v7s.json').read_text())
b=fb.Builder(3500000)
def vec(xs):
    b.StartVector(4,len(xs),4)
    for i in reversed(xs): b.PrependUOffsetTRelative(i)
    return b.EndVector()
def ints(xs): return b.CreateNumpyVector(np.array(xs,dtype=np.int32))
def buf(d=b''):
    v=b.CreateByteVector(d)
    t.BufferStart(b)
    if d:t.BufferAddData(b,v)
    buffers.append(t.BufferEnd(b))
    return len(buffers)-1
buffers=[]; tensors=[]; ops=[]; codes={}; slots={}
buf()
def tensor(shape,name='',data=None,integer=False):
    if name:
        data=bytes(int(np.prod(shape))*4)
        slots[name]=len(buffers)
    k=buf(data) if data else 0
    v=ints(shape); label=b.CreateString(name or 't'+str(len(tensors)))
    t.TensorStart(b); t.TensorAddShape(b,v);t.TensorAddName(b,label); t.TensorAddBuffer(b,k)
    if integer:t.TensorAddType(b,t.TensorType.INT32)
    tensors.append(t.TensorEnd(b));return len(tensors)-1
def const(a):
    a=np.array(a,dtype='<i4')
    return tensor(a.shape,data=a.tobytes(),integer=True)
def op(typ,args,shape,stride=1):
    out=tensor(shape)
    c=getattr(t.BuiltinOperator,typ)
    if c not in codes:
        t.OperatorCodeStart(b)
        t.OperatorCodeAddBuiltinCode(b,c);t.OperatorCodeAddDeprecatedBuiltinCode(b,c)
        if typ=='TRANSPOSE_CONV':t.OperatorCodeAddVersion(b,3)
        codes[c]=t.OperatorCodeEnd(b)
    i=ints(args); o=ints([out]); opt=None
    cls={'CONV_2D':'Conv2D','TRANSPOSE_CONV':'TransposeConv','ADD':'Add','PAD':'Pad','MUL':'Mul'}.get(typ)
    if cls:
        base=cls+'Options'
        getattr(t,base+'Start')(b)
        if 'CONV' in typ:
            for key,val in [('StrideH',stride),('StrideW',stride),('Padding',int(typ=='CONV_2D' and stride==2))]:
                getattr(t,base+'Add'+key)(b,val)
        opt=getattr(t,base+'End')(b)
    t.OperatorStart(b);t.OperatorAddInputs(b,i);t.OperatorAddOutputs(b,o)
    t.OperatorAddOpcodeIndex(b,list(codes).index(c))
    if opt:
        t.OperatorAddBuiltinOptionsType(b,getattr(t.BuiltinOptions,base))
        t.OperatorAddBuiltinOptions(b,opt)
    ops.append(t.OperatorEnd(b))
    return out
def conv(x,name):
    co,ci,_,_=meta[name+'.0.weight']['shape']
    s=2 if 'conv0.' in name else 1
    n=24 if co==48 else 12
    dims=[1,n,n,co]
    if s==2:x=op('PAD',[x,const([[0,0],[1,1],[1,1],[0,0]])],[1,2*n+2,2*n+2,ci])
    w=tensor([co,3,3,ci],name+'.0.weight')
    x=op('CONV_2D',[x,w,tensor([co],name+'.0.bias')],dims,s)
    return op('PRELU',[x,tensor([1,1,co],name+'.1.weight')],dims)
a=tensor([1,48,48,6]);x=conv(conv(a,'block0.conv0.0'),'block0.conv0.1')
skip=x
for i in range(8):
    if i==6:
        x=op('MUL',[x,tensor([96],'scale')],[1,12,12,96])
        x=op('ADD',[x,tensor([96],'shift')],[1,12,12,96])
    x=conv(x,'block0.convblock.'+str(i))
x=op('ADD',[x,skip],[1,12,12,96])
shape=[1,24,24,5]
out=op('TRANSPOSE_CONV',[const(shape),tensor([5,4,4,96],'block0.lastconv.weight'),x,tensor([5],'block0.lastconv.bias')],shape,2)
v=vec(tensors);i=ints([a]);o=ints([out]);p=vec(ops)
t.SubGraphStart(b);t.SubGraphAddTensors(b,v);t.SubGraphAddInputs(b,i);t.SubGraphAddOutputs(b,o);t.SubGraphAddOperators(b,p)
g=vec([t.SubGraphEnd(b)]);vs=vec(buffers);cs=vec(list(codes.values()))
t.ModelStart(b);t.ModelAddVersion(b,3);t.ModelAddSubgraphs(b,g);t.ModelAddBuffers(b,vs);t.ModelAddOperatorCodes(b,cs)
b.Finish(t.ModelEnd(b),file_identifier=b'TFL3')
data=bytearray(b.Output())
m=t.Model.GetRootAsModel(data,0)
slots={k:m.Buffers(v)._tab.Vector(m.Buffers(v)._tab.Offset(4)) for k,v in slots.items()}
(D/'graph.tpl').write_bytes(data)
(D/'slots.json').write_text(json.dumps(slots))
def verify():
    from ai_edge_litert.interpreter import Interpreter
    weights=np.fromfile(D/'rt_v7s.bin',dtype='<f4')
    def get(k):
        spec=meta[k]; i=spec['offset'];s=spec['shape']
        return weights[i:i+np.prod(s)].reshape(s)
    h=np.maximum(0,get('film.0.weight')[:,0]*.5+get('film.0.bias'))
    film=get('film.2.weight')@h+get('film.2.bias')
    for k,off in slots.items():
        z=film[:96]+1 if k=='scale' else film[96:] if k=='shift' else get(k)
        if z.ndim==4:z=z.transpose(1,2,3,0) if 'lastconv' in k else z.transpose(0,2,3,1)
        data[off:off+z.nbytes]=z.tobytes()
    it=Interpreter(model_content=bytes(data),num_threads=2)
    it.allocate_tensors()
    src=np.zeros((1,48,48,6),dtype=np.float32)
    src[:,12:32,8:23,:3]=1;src[:,12:32,12:27,3:]=1
    it.set_tensor(it.get_input_details()[0]['index'],src);it.invoke()
    flow=it.get_tensor(it.get_output_details()[0]['index'])
    assert flow.shape==(1,24,24,5) and np.isfinite(flow).all()
    print('Synthetic moving square, median dx, dy, logit', np.median(flow[0,7:15,6:11],axis=(0,1)))
if __name__=='__main__':verify()
