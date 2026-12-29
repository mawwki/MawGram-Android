"""Exercise both fragment backends with Skia and EGL/Mesa (skia-python + PyOpenGL + numpy).
Run with the output directory of MawStudioCheck.kt, optionally followed by the HTML reference.
"""
import os
import re
import sys
from pathlib import Path

os.environ.setdefault('PYOPENGL_PLATFORM', 'egl')
os.environ.setdefault('EGL_PLATFORM', 'surfaceless')

import numpy as np
import skia
from OpenGL import EGL as egl, GL as gl
from OpenGL.GL.shaders import compileProgram, compileShader

folder = Path(sys.argv[1])
sources = sorted(folder.glob('*.agsl'))
assert len(sources) == 6, 'Expected six native wallpapers'
reference = []
if len(sys.argv) > 2:
    text = Path(sys.argv[2]).read_text()
    common = re.search(r'const COMMON_GLSL = \`([^\`]+)\`', text)[1]
    reference = [common + shader for shader in re.findall(r'COMMON_GLSL \+ \`([^\`]+)\`', text)]
    assert len(reference) == 6

display = egl.eglGetDisplay(egl.EGL_DEFAULT_DISPLAY)
egl.eglInitialize(display, None, None)
attrs = [egl.EGL_SURFACE_TYPE, egl.EGL_PBUFFER_BIT, egl.EGL_RENDERABLE_TYPE, egl.EGL_OPENGL_ES2_BIT,
         egl.EGL_RED_SIZE, 8, egl.EGL_GREEN_SIZE, 8, egl.EGL_BLUE_SIZE, 8, egl.EGL_ALPHA_SIZE, 8, egl.EGL_NONE]
configs = (egl.EGLConfig * 1)()
egl.eglChooseConfig(display, attrs, configs, 1, egl.EGLint())
surface = egl.eglCreatePbufferSurface(display, configs[0], [egl.EGL_WIDTH, 1080, egl.EGL_HEIGHT, 2280, egl.EGL_NONE])
ctx = egl.eglCreateContext(display, configs[0], egl.EGL_NO_CONTEXT, [egl.EGL_CONTEXT_CLIENT_VERSION, 2, egl.EGL_NONE])
egl.eglMakeCurrent(display, surface, surface, ctx)


def program(fragment):
    return compileProgram(
        compileShader('attribute vec2 p; void main(){gl_Position=vec4(p,0.,1.);}', gl.GL_VERTEX_SHADER),
        compileShader(fragment, gl.GL_FRAGMENT_SHADER))


def gles(prog, ref):
    gl.glUseProgram(prog)
    position = gl.glGetAttribLocation(prog, 'p')
    gl.glEnableVertexAttribArray(position)
    vertices = np.array([-1, -1, 3, -1, -1, 3], dtype=np.float32)
    gl.glVertexAttribPointer(position, 2, gl.GL_FLOAT, False, 0, vertices)
    gl.glViewport(0, 0, w, h)
    gl.glUniform2f(gl.glGetUniformLocation(prog, 'u_res'), w, h)
    gl.glUniform1f(gl.glGetUniformLocation(prog, 'u_phase'), phase)
    gl.glUniform1f(gl.glGetUniformLocation(prog, 'u_dark'), dark)
    if ref:
        gl.glUniform3f(gl.glGetUniformLocation(prog, 'u_accent'), *(c / 255. for c in bytes.fromhex(accent)))
    else:
        gl.glUniform3fv(gl.glGetUniformLocation(prog, 'u_palette[0]'), 6, palette)
        gl.glUniform4f(gl.glGetUniformLocation(prog, 'u_rotation'), *rotation())
    gl.glDrawArrays(gl.GL_TRIANGLES, 0, 3)
    data = gl.glReadPixels(0, 0, w, h, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE)
    image = np.frombuffer(data, np.uint8).reshape(h, w, 4)
    return image[::-1] if ref else image


def rotation():
    return (np.cos(phase), np.sin(phase), np.cos(2 * phase + 1.1), np.sin(2 * phase + 1.1))


def agsl(effect):
    data = np.array([w, h, phase, dark, *palette, *rotation()], dtype=np.float32)
    shader = effect.makeShader(skia.Data.MakeWithCopy(data.tobytes()))
    canvas = skia.Surface(w, h)
    canvas.getCanvas().drawPaint(skia.Paint(Shader=shader))
    return canvas.makeImageSnapshot().toarray(colorType=skia.ColorType.kRGBA_8888_ColorType)


for index, src in enumerate(sources):
    effect = skia.RuntimeEffect.MakeForShader(src.read_text())
    shader = program(src.with_suffix('.glsl').read_text())
    window = program(src.with_suffix('.window').read_text())
    refprog = program(reference[index]) if reference else None
    errors = []
    for dark, accent, phase, w, h in [(1, '7CC6E8', 0., 102, 220), (0, 'E88B6A', 2.3, 220, 112),
                                      (1, '7CC6E8', 3.14, 102, 220), (0, '7CC6E8', 0., 102, 220),
                                      (1, '7CC6E8', 1., 1080, 2280)]:
        palette = np.loadtxt(folder / f'{accent}-{dark}', dtype=np.float32)
        frame = gles(shader, False)
        # EGL window buffers and the readback shader have opposite row origins.
        expected = frame
        if reference:
            classic = gles(refprog, True)
            print(src.name, 'desktop difference after phone reframing', np.abs(frame.astype(float) - classic).mean())
        for image in (gles(window, False)[::-1], agsl(effect)):
            assert image[:, :, :3].std() > 5, (src, 'empty wallpaper')
            assert image[:, :, 3].min() == 255, (src, 'transparent pixels')
            errors.append(np.abs(image.astype(float) - expected).mean())
    dark, phase, w, h = 1, 1., 180, 180
    centre = gles(shader, False)
    for w, h in ((180, 390), (180, 400), (180, 420), (420, 180)):
        image = gles(shader, False)
        x, y = (w - 180) // 2, (h - 180) // 2
        # The fan opens from the bottom-right. Other effects are centred.
        if index == 0:
            x, y = w - 180, h - 180
        crop = image[y:y + 180, x:x + 180]
        assert np.abs(crop.astype(float) - centre).mean() < 4, (src, w, h, 'stretched')
        phase = 2.
        moved = gles(shader, False)
        assert np.abs(moved.astype(float) - image).mean() > 2, (src, w, h, 'frozen')
        phase = 1.
    print(src.name, 'maximum mean absolute error', round(max(errors), 3))
    assert max(errors) < 1.5, (src, errors)
