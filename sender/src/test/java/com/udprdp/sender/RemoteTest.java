package com.udprdp.sender;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import android.app.*;
import android.view.*;
import android.widget.*;
import android.os.*;
import static android.view.KeyEvent.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w960dp-h540dp-land")
public class RemoteTest {
 static View focus(Activity a) {
  return a.getWindow().getDecorView().findFocus();
 }
 static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
 static void key(Window.Callback a,int k){
  a.dispatchKeyEvent(new KeyEvent(ACTION_DOWN,k));
  a.dispatchKeyEvent(new KeyEvent(ACTION_UP,k)); idle();
 }
 static String label(View v){
  if(v==null)return "no focus";
  if(v instanceof TextView)return ((TextView)v).getText().toString();
  if(v.getContentDescription()!=null)return v.getContentDescription().toString();
  if(v instanceof ViewGroup){
   String s="";
   ViewGroup g=(ViewGroup)v;
   for(int i=0;i<g.getChildCount();i++)s+=label(g.getChildAt(i));
   return s;
  }
  return "";
 }
 static void check(View v,String expected){
  String got=label(v);
  assertTrue("expected "+expected+" got "+got,got.contains(expected));
  assertTrue(v.isShown());
 }
 @Test public void launcherRemembersFocusOnly(){
  RuntimeEnvironment.getApplication().getSharedPreferences("application_role",0).edit().putString("mode","receive").commit();
  try(var ctrl=Robolectric.buildActivity(ModeLauncherActivity.class).setup()){
   Activity a=ctrl.get();idle();
   assertFalse(a.isFinishing());check(focus(a),"接收");
   key(a,KEYCODE_DPAD_UP);check(focus(a),"发送");key(a,KEYCODE_DPAD_CENTER);
   assertEquals(MainActivity.class.getName(),Shadows.shadowOf(a).getNextStartedActivity().getComponent().getClassName());
  }
 }
 @Test public void senderCanReturnAndMoveThroughSettings(){
  try(var ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctrl.get();idle();
   check(focus(a),"开始投屏");
   key(a,KEYCODE_DPAD_DOWN);check(focus(a),"手动连接");
   key(a,KEYCODE_DPAD_CENTER);Dialog d=ShadowDialog.getLatestDialog();check(d.getCurrentFocus(),"1");
   key(d,KEYCODE_DPAD_RIGHT);check(d.getCurrentFocus(),"2");
   key(d,KEYCODE_BACK);assertFalse(d.isShowing());
   key(a,KEYCODE_DPAD_RIGHT);check(focus(a),"投屏设置");
   key(a,KEYCODE_DPAD_CENTER);check(focus(a),"画质预设");
   key(a,KEYCODE_DPAD_DOWN);check(focus(a),"连接方式");
   key(a,KEYCODE_DPAD_CENTER);d=ShadowDialog.getLatestDialog();check(d.getCurrentFocus(),"WI-FI");
   key(d,KEYCODE_DPAD_DOWN);check(d.getCurrentFocus(),"ADB USB");
   key(d,KEYCODE_BACK);check(focus(a),"连接方式");
   a.onBackPressed();idle();check(focus(a),"投屏设置");
   key(a,KEYCODE_DPAD_DOWN);check(focus(a),"切换模式");key(a,KEYCODE_DPAD_CENTER);
   assertEquals(ModeLauncherActivity.class.getName(),Shadows.shadowOf(a).getNextStartedActivity().getComponent().getClassName());
  }
 }
 @Test public void receiverCanReturn(){
  try(var ctrl=Robolectric.buildActivity(com.udprdp.receiver.MainActivity.class).setup()){
   Activity a=ctrl.get();idle();
   check(focus(a),"接收设置");
   key(a,KEYCODE_DPAD_RIGHT);check(focus(a),"网络诊断");
   key(a,KEYCODE_DPAD_CENTER);Dialog d=ShadowDialog.getLatestDialog();check(d.getCurrentFocus(),"测试指定 IP");
   key(d,KEYCODE_BACK);
   a.onBackPressed();idle();
   assertEquals(ModeLauncherActivity.class.getName(),Shadows.shadowOf(a).getNextStartedActivity().getComponent().getClassName());
  }
 }

 @Test @Config(qualifiers="w360dp-h800dp-port")
 public void portraitSenderReturnsWithBack(){
  try(var ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctrl.get();idle();
   check(focus(a),"开始投屏");
   key(a,KEYCODE_DPAD_DOWN);key(a,KEYCODE_DPAD_RIGHT);
   key(a,KEYCODE_DPAD_CENTER);check(focus(a),"画质预设");
   a.onBackPressed();idle();check(focus(a),"投屏设置");
   a.onBackPressed();idle();
   assertEquals(ModeLauncherActivity.class.getName(),Shadows.shadowOf(a).getNextStartedActivity().getComponent().getClassName());
  }
 }
 @Test public void customPageOpensAndSliderSteps(){
  try(var ctrl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctrl.get();idle();
   key(a,KEYCODE_DPAD_DOWN);key(a,KEYCODE_DPAD_RIGHT);key(a,KEYCODE_DPAD_CENTER);
   key(a,KEYCODE_DPAD_CENTER);
   Dialog presets=ShadowDialog.getLatestDialog();
   for(int n=0;n<4;n++) key(presets,KEYCODE_DPAD_UP);
   for(int n=0;n<3;n++) key(presets,KEYCODE_DPAD_DOWN);
   check(presets.getCurrentFocus(),"自定义");
   key(presets,KEYCODE_DPAD_CENTER);
   Dialog custom=ShadowDialog.getLatestDialog();
   check(custom.getCurrentFocus(),"画面质量");
   key(custom,KEYCODE_DPAD_CENTER);
   Dialog video=ShadowDialog.getLatestDialog();
   check(video.getCurrentFocus(),"硬件编码器");
   key(video,KEYCODE_DPAD_DOWN);check(video.getCurrentFocus(),"分辨率");
   key(video,KEYCODE_DPAD_CENTER);Dialog resolution=ShadowDialog.getLatestDialog();
   assertNotSame(video,resolution);
   key(resolution,KEYCODE_BACK);
   key(video,KEYCODE_DPAD_DOWN);key(video,KEYCODE_DPAD_DOWN);
   check(video.getCurrentFocus(),"目标码率");
   String before=label(video.getCurrentFocus());
   key(video,KEYCODE_DPAD_RIGHT);assertNotEquals(before,label(video.getCurrentFocus()));
   key(video,KEYCODE_BACK);key(custom,KEYCODE_BACK);
   check(focus(a),"画质预设");
  }
 }
}
