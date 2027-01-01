package local.mawgram.glass;

import android.graphics.Rect;
import android.view.*;
import java.lang.reflect.Field;

/** Observe the native queue for both the old external layer and its composited replacement. */
final class StudioTarget {
    static View view(ViewGroup backdrop) {
        if(backdrop.getChildCount()!=1)throw new AssertionError("Expected one wallpaper producer");
        View view=backdrop.getChildAt(0);
        if(!(view instanceof TextureView)&&!(view instanceof SurfaceView))throw new AssertionError("No EGL consumer");
        return view;
    }
    static Surface surface(View view) {
        if(view instanceof SurfaceView)return ((SurfaceView)view).getHolder().getSurface();
        try{Field f=view.getClass().getDeclaredField("surface");f.setAccessible(true);return (Surface)f.get(view);}catch(Exception e){throw new AssertionError(e);}
    }
    static Rect buffer(View view) {
        if(view instanceof SurfaceView)return ((SurfaceView)view).getHolder().getSurfaceFrame();
        try{Field w=view.getClass().getDeclaredField("bufferWidth"),h=view.getClass().getDeclaredField("bufferHeight");w.setAccessible(true);h.setAccessible(true);return new Rect(0,0,w.getInt(view),h.getInt(view));}catch(Exception e){throw new AssertionError(e);}
    }
    static void changed(View view,int width,int height) {
        if(view instanceof TextureView){TextureView texture=(TextureView)view;texture.getSurfaceTextureListener().onSurfaceTextureSizeChanged(texture.getSurfaceTexture(),width,height);}
        else {SurfaceHolder holder=((SurfaceView)view).getHolder();((SurfaceHolder.Callback)view).surfaceChanged(holder,android.graphics.PixelFormat.RGBA_8888,width,height);}
    }
}
