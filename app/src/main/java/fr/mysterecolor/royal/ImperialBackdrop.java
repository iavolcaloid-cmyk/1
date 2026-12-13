package fr.mysterecolor.royal;
import android.graphics.*;import android.graphics.drawable.Drawable;import java.util.*;
/** Botanical frame confined to a reserved margin; no stretched texture or raster asset. */
final class ImperialBackdrop extends Drawable {
 final Paint paint=new Paint(3);final float density;final Path stem=new Path();final ArrayList<Path> leaves=new ArrayList<>(),veins=new ArrayList<>();
 final Shader gold=new LinearGradient(6,0,31,0,new int[]{0xff8b622f,0xffc5984f,0xfff3dba0,0xffab7d3b},new float[]{0,.35f,.68f,1},Shader.TileMode.CLAMP);
 ImperialBackdrop(float d){density=d;stem.moveTo(17,0);stem.cubicTo(7,62,28,112,17,188);for(int n=0;n<16;n++){float y=12+n*10.5f,x=17+(float)Math.sin(y*.035f)*3;int sign=n%2==0?-1:1;Path leaf=new Path();leaf.moveTo(x,y);leaf.cubicTo(x+sign*5,y-1,x+sign*11,y-7,x+sign*12,y-15);leaf.cubicTo(x+sign*3,y-14,x+sign*1,y-5,x,y);leaf.close();leaves.add(leaf);Path vein=new Path();vein.moveTo(x,y);vein.quadTo(x+sign*5,y-7,x+sign*12,y-15);veins.add(vein);}}
 @Override public void draw(Canvas canvas){Rect bounds=getBounds();float w=bounds.width()/density,h=bounds.height()/density;canvas.save();canvas.translate(bounds.left,bounds.top);canvas.scale(density,density);paint.setShader(new LinearGradient(0,0,w,h,new int[]{0xff391329,0xff1c0917,0xff351027},null,Shader.TileMode.CLAMP));paint.setStyle(Paint.Style.FILL);canvas.drawRect(0,0,w,h,paint);paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1);paint.setColor(0xffc29b56);canvas.drawRoundRect(5,5,w-5,h-5,16,16,paint);paint.setColor(0xff6e4c30);canvas.drawRoundRect(9,9,w-9,h-9,12,12,paint);
  float length=Math.min(188,(h-80)/2);for(int side=0;side<2;side++){canvas.save();if(side==1){canvas.translate(w,0);canvas.scale(-1,1);}branch(canvas,0,31,length,false);branch(canvas,0,h-31,length,true);if(h>580){float middle=(h-188)/2;branch(canvas,0,middle,188,false);}canvas.restore();}
  canvas.restore();paint.setShader(null);paint.setStyle(Paint.Style.FILL);
 }
 void branch(Canvas c,float x,float y,float length,boolean reverse){c.save();c.translate(x,y);if(reverse)c.scale(1,-1);c.clipRect(1,-18,34,length+2);paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(.85f);paint.setColor(0xffab8145);c.drawPath(stem,paint);paint.setStyle(Paint.Style.FILL);paint.setShader(gold);for(Path leaf:leaves)c.drawPath(leaf,paint);paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setColor(0xff6e4829);paint.setStrokeWidth(.35f);for(Path vein:veins)c.drawPath(vein,paint);c.restore();}
 @Override public void setAlpha(int a){paint.setAlpha(a);}@Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);}@Override public int getOpacity(){return PixelFormat.OPAQUE;}
}
