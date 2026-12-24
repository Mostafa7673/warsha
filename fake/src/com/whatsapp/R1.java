package com.whatsapp;
import android.app.*;import android.content.*;
// بديل للتجربة على الموبايل الوهمي بس: بيطلّع إشعار جروب بشكل إشعارات الواتساب
public class R1 extends BroadcastReceiver{
 public void onReceive(Context c,Intent i){
  NotificationManager m=c.getSystemService(NotificationManager.class);
  m.createNotificationChannel(new NotificationChannel("g","g",NotificationManager.IMPORTANCE_HIGH));
  String g=i.getStringExtra("g"),s=i.getStringExtra("s"),t=i.getStringExtra("t");int id=i.getIntExtra("id",1);
  Notification.Builder b=new Notification.Builder(c,"g").setSmallIcon(android.R.drawable.stat_notify_chat).setGroup("wa");
  if(i.getBooleanExtra("old",false))b.setContentTitle(g+": "+s).setContentText(t);
  else b.setStyle(new Notification.MessagingStyle(new Person.Builder().setName("You").build()).setConversationTitle(g).setGroupConversation(true).addMessage(t,System.currentTimeMillis(),new Person.Builder().setName(s).build()));
  m.notify("m",id,b.build());
  m.notify("sum",0,new Notification.Builder(c,"g").setSmallIcon(android.R.drawable.stat_notify_chat).setGroup("wa").setGroupSummary(true).setContentTitle("WhatsApp").setContentText(t).build());
 }}
