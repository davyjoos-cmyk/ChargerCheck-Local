package t.player;
import android.app.*; import android.content.Intent; import android.media.*; import android.os.IBinder;
public class P extends Service {
  AudioTrack t;
  public IBinder onBind(Intent i){return null;}
  public int onStartCommand(Intent i,int f,int id){
    NotificationManager n=getSystemService(NotificationManager.class); n.createNotificationChannel(new NotificationChannel("a","a",2));
    startForeground(1,new Notification.Builder(this,"a").setSmallIcon(android.R.drawable.ic_media_play).build());
    short[] s=new short[44100]; for(int k=0;k<s.length;k++) s[k]=(short)(3000*Math.sin(k*0.06));
    t=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
      .setAudioFormat(new AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
      .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(88200).build();
    t.write(s,0,s.length); t.setLoopPoints(0,44100,-1); t.play(); return START_NOT_STICKY; }
  public void onDestroy(){ t.stop(); t.release(); }
}
