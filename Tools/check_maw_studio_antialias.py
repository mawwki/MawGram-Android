#!/usr/bin/env python3
"""Compare actual contour pixels to an 8x area-sampled reference (Skia/numpy)."""
from pathlib import Path
import numpy as np,skia
import sys
# Generated shader directory (MawStudioCheck.kt), baseline effect, optional candidate effect.
b=Path(sys.argv[1]);old=Path(sys.argv[2]).read_text()
root=Path(__file__).resolve().parents[1]
new=(root/'TMessagesProj/src/main/assets/shaders/maw_studio/5.glsl').read_text()
candidate=Path(sys.argv[3]).read_text() if len(sys.argv)>3 else new
src=(b/'5.agsl').read_text()
convert=lambda s:s.replace('mediump ','').replace('vec2','float2').replace('vec3','float3').replace('vec4','float4').replace('mat2','float2x2')
assert convert(new) in src
before=skia.RuntimeEffect.MakeForShader(src.replace(convert(new),convert(old)))
after=skia.RuntimeEffect.MakeForShader(src.replace(convert(new),convert(candidate)))
def draw(effect,w,h,phase,dark):
 palette=np.loadtxt(b/('7CC6E8-'+str(dark)),dtype=np.float32)
 data=np.array([w,h,phase,dark,*palette,np.cos(phase),np.sin(phase),np.cos(2*phase+1.1),np.sin(2*phase+1.1)],dtype=np.float32)
 shader=effect.makeShader(skia.Data.MakeWithCopy(data.tobytes()))
 surface=skia.Surface(w,h);surface.getCanvas().drawPaint(skia.Paint(Shader=shader))
 return surface.makeImageSnapshot().toarray(colorType=skia.ColorType.kRGBA_8888_ColorType)[:,:,:3].astype(float)
old_error=new_error=0
for w,h in [(72,144),(144,72),(128,256)]:
 for phase in [0.,1.7]:
  ref=draw(before,w*8,h*8,phase,1).reshape(h,8,w,8,3).mean(axis=(1,3))
  old_err=np.mean((draw(before,w,h,phase,1)-ref)**2)
  new_err=np.mean((draw(after,w,h,phase,1)-ref)**2)
  old_error+=old_err;new_error+=new_err
  print(f'{w}x{h} phase={phase}: unfiltered MSE {old_err:.3f}, filtered {new_err:.3f}')
print('Aggregate error ratio',new_error/old_error)
assert new_error<old_error*.98,'No measured antialias improvement'
