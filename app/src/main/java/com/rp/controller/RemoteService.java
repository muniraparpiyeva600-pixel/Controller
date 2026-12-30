package com.rp.controller;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.content.pm.ServiceInfo;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;

public class RemoteService extends Service {
    private static final int PORT=5050, DISCOVERY=5051;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private ServerSocket server;
    private ExecutorService pool=Executors.newCachedThreadPool();
    private HandlerThread captureThread;
    private Handler captureHandler;
    private volatile Socket client;
    private volatile DataOutputStream out;
    private volatile long frameCount = 0;
    private final Set<String> allowed = Collections.synchronizedSet(new HashSet<>());

    @Override public void onCreate() {
        super.onCreate();
        loadAllowed();
        createChannel();
        Notification n = new Notification.Builder(this,"lan_remote")
                .setContentTitle("LAN Remote faol")
                .setContentText("Ekran ulashish faol — to‘xtatish uchun ilovani oching.")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true).build();
        if(Build.VERSION.SDK_INT>=29) startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(10,n);
        startServer();
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent!=null && intent.hasExtra("resultData")) {
            int code=intent.getIntExtra("resultCode",Activity.RESULT_CANCELED);
            Intent data=intent.getParcelableExtra("resultData");
            if(data!=null) startCapture(code,data);
        }
        return START_STICKY;
    }

    private void createChannel() {
        if(Build.VERSION.SDK_INT>=26) {
            NotificationChannel c=new NotificationChannel("lan_remote","LAN Remote",NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(c);
        }
    }

    private void loadAllowed() {
        String s=getSharedPreferences("auth",0).getString("allowed","");
        if(!s.isEmpty()) allowed.addAll(Arrays.asList(s.split(",")));
    }
    private void saveAllowed() {
        getSharedPreferences("auth",0).edit().putString("allowed",String.join(",",allowed)).apply();
    }

    private void startServer() {
        pool.execute(() -> {
            try {
                server=new ServerSocket(PORT);
                while(!server.isClosed()) {
                    Socket s=server.accept();
                    pool.execute(() -> handleClient(s));
                }
            } catch(Exception ignored) {}
        });
        pool.execute(this::beacon);
    }

    private void beacon() {
        try(DatagramSocket ds=new DatagramSocket()) {
            ds.setBroadcast(true);
            while(!Thread.currentThread().isInterrupted()) {
                String name=android.os.Build.MODEL;
                byte[] b=("LANREMOTE|"+name).getBytes("UTF-8");
                ds.send(new DatagramPacket(b,b.length,InetAddress.getByName("255.255.255.255"),DISCOVERY));
                Thread.sleep(1500);
            }
        } catch(Exception ignored) {}
    }

    private void handleClient(Socket s) {
        String ip=s.getInetAddress().getHostAddress();
        try {
            DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
            DataOutputStream o=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
            String hello=in.readUTF();
            if(!hello.startsWith("HELLO|")) { s.close(); return; }

            loadAllowed();
            if(!allowed.contains(ip)) {
                getSharedPreferences("auth",0).edit().putString("pending_ip",ip).apply();
                showApprovalNotification(ip);
                o.writeUTF("AUTH_REQUIRED"); o.flush();
                s.close();
                return;
            }

            o.writeUTF("OK"); o.flush();
            client=s; out=o;
            while(!s.isClosed()) {
                String cmd=in.readUTF();
                handleCommand(cmd);
            }
        } catch(Exception ignored) {
            try{s.close();}catch(Exception e){}
        }
    }

    private void showApprovalNotification(String ip) {
        try {
            Intent open = new Intent(this, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 55, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this,"lan_remote")
                    .setContentTitle("LAN Remote: yangi ruxsat so‘rovi")
                    .setContentText(ip + " ulanishni so‘radi. Bosing va ruxsat bering.")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentIntent(pi)
                    .setAutoCancel(true).build();
            if (Build.VERSION.SDK_INT < 33 ||
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                getSystemService(NotificationManager.class).notify(55,n);
            }
        } catch(Exception ignored) {}
    }

    private void handleCommand(String cmd) {
        try {
            if(cmd.equals("BACK")) {
                if(RemoteAccessibilityService.instance!=null) RemoteAccessibilityService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            } else if(cmd.equals("HOME")) {
                if(RemoteAccessibilityService.instance!=null) RemoteAccessibilityService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
            } else if(cmd.equals("RECENTS")) {\n                if(RemoteAccessibilityService.instance!=null) RemoteAccessibilityService.instance.recents();\n            } else if(cmd.startsWith("TOUCH|")) {
                String[] p=cmd.split("\\|");
                float x=Float.parseFloat(p[1]), y=Float.parseFloat(p[2]);
                if(RemoteAccessibilityService.instance!=null) RemoteAccessibilityService.instance.tap(x,y);
            } else if(cmd.startsWith("SWIPE|")) {
                String[] p=cmd.split("\\|");
                float x1=Float.parseFloat(p[1]), y1=Float.parseFloat(p[2]);
                float x2=Float.parseFloat(p[3]), y2=Float.parseFloat(p[4]);
                if(RemoteAccessibilityService.instance!=null) RemoteAccessibilityService.instance.swipe(x1,y1,x2,y2);
            }
        } catch(Exception ignored) {}
    }

    private void startCapture(int code, Intent data) {
        MediaProjectionManager mpm=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        projection=mpm.getMediaProjection(code,data);
        if(projection==null) return;
        DisplayMetrics dm=getResources().getDisplayMetrics();
        int w=Math.min(dm.widthPixels,900);
        int h=Math.min(dm.heightPixels,1600);
        if (w <= 0 || h <= 0) return;

        if (captureThread != null) {
            try { captureThread.quitSafely(); } catch (Exception ignored) {}
        }
        captureThread = new HandlerThread("LANRemoteCapture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());

        reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2);

        // Callbackni virtual display yaratilishidan OLDIN ro‘yxatdan o‘tkazamiz.
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                try { if (display != null) display.release(); } catch (Exception ignored) {}
                display = null;
            }
        }, captureHandler);

        reader.setOnImageAvailableListener(this::sendFrame, captureHandler);

        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION;

        display=projection.createVirtualDisplay(
                "LANRemote",
                w,h,dm.densityDpi,
                flags,
                reader.getSurface(),null,captureHandler);
    }

    private void sendFrame(ImageReader r) {
        // Har bir kadr JPEG sifatida yuboriladi; controller aynan shu length-prefixed formatni o‘qiydi.
        if(out==null || client==null || client.isClosed()) return;
        Image image=null;
        try {
            image=r.acquireLatestImage();
            if(image==null) return;
            Image.Plane p=image.getPlanes()[0];
            ByteBuffer buf=p.getBuffer();
            int width=image.getWidth(), height=image.getHeight();
            int pixelStride=p.getPixelStride(), rowStride=p.getRowStride();

            if (width <= 0 || height <= 0 || pixelStride <= 0) return;

            int rowPadding=Math.max(0,rowStride-pixelStride*width);
            Bitmap raw=Bitmap.createBitmap(
                    width + rowPadding/pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888);
            raw.copyPixelsFromBuffer(buf);
            Bitmap bm = raw;
            if (raw.getWidth() != width) {
                bm=Bitmap.createBitmap(raw,0,0,width,height);
                raw.recycle();
            }
            ByteArrayOutputStream baos=new ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.JPEG,55,baos);
            byte[] bytes=baos.toByteArray();
            if (bytes.length == 0) return;
            if(bytes.length > 0 && bytes.length < 2000000) {
                DataOutputStream targetOut = out;
                Socket targetClient = client;
                if (targetOut != null && targetClient != null && !targetClient.isClosed()) {
                    synchronized(this) {
                        targetOut.writeInt(bytes.length);
                        targetOut.write(bytes);
                        targetOut.flush();
                        frameCount++;
                    }
                }
            }
            bm.recycle();
        } catch(Exception e) {
            try { getSharedPreferences("debug",0).edit().putString("last_capture_error", String.valueOf(e)).apply(); } catch(Exception ignored) {}
            try{client.close();}catch(Exception ignored){}
            out=null; client=null;
        } finally { if(image!=null) image.close(); }
    }

    @Override public void onDestroy() {
        try{if(server!=null)server.close();}catch(Exception ignored){}
        try{if(client!=null)client.close();}catch(Exception ignored){}
        try{if(display!=null)display.release();}catch(Exception ignored){}
        try{if(reader!=null)reader.close();}catch(Exception ignored){}
        try{if(projection!=null)projection.stop();}catch(Exception ignored){}
        try{if(captureThread!=null)captureThread.quitSafely();}catch(Exception ignored){}
        pool.shutdownNow();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent){ return null; }
}
