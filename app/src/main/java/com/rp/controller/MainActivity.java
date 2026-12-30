package com.rp.controller;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.projection.MediaProjectionManager;
import android.media.projection.MediaProjectionConfig;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 1001;
    private static final int REQ_NOTIFY = 1002;

    private LinearLayout root;
    private TextView status;
    private ImageView screenView;
    private float downX, downY;
    private long downAt;
    private final List<String> devices = new ArrayList<>();
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private Socket socket;
    private DataInputStream input;
    private DataOutputStream output;
    private volatile boolean connected = false;
    private volatile long receivedFrames = 0;
    private int remoteImageWidth = 0, remoteImageHeight = 0;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        showHome();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setPadding(24,18,24,18);
        return t;
    }

    private Button button(String s) {
        Button b = new Button(this); b.setText(s); return b;
    }

    private void showHome() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(24,24,24,24);
        root.addView(text("LAN Remote", 28));
        root.addView(text("Bir xil Wi-Fi tarmog‘idagi o‘zingizga tegishli qurilmalarni boshqarish.", 16));
        Button controller = button("📱 Boshqaruvchi telefon");
        Button target = button("🖥️ Boshqariladigan telefon");
        root.addView(controller); root.addView(target);
        controller.setOnClickListener(v -> showController());
        target.setOnClickListener(v -> showTarget());
        setContentView(root);
    }

    private void showTarget() {
        root.removeAllViews();
        root.addView(text("🖥️ Boshqariladigan telefon", 24));
        status = text("1) Accessibility xizmatini yoqing.\n2) Keyin ekran ulashishni boshlang.", 16);
        root.addView(status);
        Button access = button("♿ Accessibility sozlamalarini ochish");
        root.addView(access);
        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        Button start = button("Ekran ulashishni boshlash");
        root.addView(start);
        start.setOnClickListener(v -> requestCapture());
        Button stop = button("Ulashishni to‘xtatish");
        root.addView(stop);
        stop.setOnClickListener(v -> {
            stopService(new Intent(this, RemoteService.class));
            status.setText("Ulashish to‘xtatildi.");
        });
        Button back = button("← Orqaga");
        root.addView(back);
        back.setOnClickListener(v -> showHome());
    }

    private void requestCapture() {
        MediaProjectionManager mpm = (MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ can default to app-window sharing. Force the full display.
            MediaProjectionConfig config = MediaProjectionConfig.createConfigForDefaultDisplay();
            startActivityForResult(mpm.createScreenCaptureIntent(config), REQ_CAPTURE);
        } else {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req,res,data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            Intent i = new Intent(this, RemoteService.class);
            i.putExtra("resultCode", res);
            i.putExtra("resultData", data);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            if (status != null) status.setText("🟢 LAN server ishlayapti. Boshqaruvchi ulanishini kutmoqda.");
        }
    }

    private void showController() {
        root.removeAllViews();
        root.addView(text("📱 Boshqaruvchi", 24));
        status = text("Qurilmalar qidirilmoqda...", 16);
        root.addView(status);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this); scroll.addView(list); root.addView(scroll, new LinearLayout.LayoutParams(-1,0,1));
        Button refresh = button("🔄 Qayta qidirish");
        root.addView(refresh);
        Button back = button("← Orqaga"); root.addView(back); back.setOnClickListener(v -> showHome());
        refresh.setOnClickListener(v -> { list.removeAllViews(); devices.clear(); discover(list); });
        discover(list);
    }

    private void discover(LinearLayout list) {
        status.setText("Qurilmalar qidirilmoqda...");
        pool.execute(() -> {
            try (DatagramSocket ds = new DatagramSocket(5051)) {
                ds.setReuseAddress(true);
                ds.setBroadcast(true);
                ds.setSoTimeout(5000);
                byte[] buf = new byte[512];
                long end = System.currentTimeMillis()+5000;
                while(System.currentTimeMillis()<end) {
                    DatagramPacket p = new DatagramPacket(buf,buf.length);
                    try { ds.receive(p); } catch (SocketTimeoutException e) { break; }
                    String msg = new String(p.getData(),0,p.getLength(),"UTF-8");
                    if (msg.startsWith("LANREMOTE|")) {
                        String ip = p.getAddress().getHostAddress();
                        String label = msg.substring("LANREMOTE|".length());
                        String row = label + "  •  " + ip;
                        if (!devices.contains(ip)) {
                            devices.add(ip);
                            runOnUiThread(() -> {
                                Button b = button(row);
                                list.addView(b);
                                b.setOnClickListener(v -> connect(ip));
                            });
                        }
                    }
                }
            } catch(Exception e) {
                runOnUiThread(() -> status.setText("Qidiruv xatosi: " + e.getMessage()));
            }
            runOnUiThread(() -> {
                if (devices.isEmpty()) status.setText("Qurilma topilmadi. Target telefonda server yoqilganini tekshiring.");
                else status.setText("Topilgan qurilmalar: " + devices.size());
            });
        });
    }

    private void connect(String ip) {
        status.setText("Ulanmoqda: " + ip);
        pool.execute(() -> {
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(ip,5050),4000);
                input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                output.writeUTF("HELLO|" + getLocalIp());
                output.flush();
                String response = input.readUTF();
                if ("AUTH_REQUIRED".equals(response)) {
                    runOnUiThread(() -> status.setText("⏳ Target telefonda ruxsat oynasini tasdiqlang..."));
                    try { socket.close(); } catch (Exception ignored) {}
                    // Targetda "Doim ruxsat berish" bosilgach, avtomatik qayta urinadi.
                    for (int attempt = 0; attempt < 30; attempt++) {
                        Thread.sleep(1000);
                        try {
                            socket = new Socket();
                            socket.connect(new InetSocketAddress(ip,5050),2000);
                            input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                            output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                            output.writeUTF("HELLO|" + getLocalIp());
                            output.flush();
                            response = input.readUTF();
                            if ("OK".equals(response)) break;
                            socket.close();
                        } catch (Exception retryError) {
                            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
                        }
                        if (attempt == 29) throw new IOException("Target telefonda ruxsat berilgandan keyin qayta urinib ko‘ring.");
                    }
                }
                if (!"OK".equals(response)) throw new IOException("Target ruxsat bermadi.");
                connected = true;
                runOnUiThread(this::showRemoteScreen);
                receiveFrames();
            } catch(Exception e) {
                runOnUiThread(() -> status.setText("Ulanish xatosi: " + e.getMessage()));
            }
        });
    }

    private String getLocalIp() {
        try {
            for (Enumeration<NetworkInterface> en=NetworkInterface.getNetworkInterfaces(); en.hasMoreElements();) {
                NetworkInterface ni=en.nextElement();
                for (Enumeration<InetAddress> a=ni.getInetAddresses(); a.hasMoreElements();) {
                    InetAddress x=a.nextElement();
                    if (!x.isLoopbackAddress() && x instanceof Inet4Address) return x.getHostAddress();
                }
            }
        } catch(Exception ignored) {}
        return "unknown";
    }

    private void showRemoteScreen() {
        root.removeAllViews();
        root.addView(text("🟢 Ulangan",18));
        screenView = new ImageView(this);
        screenView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        screenView.setBackgroundColor(0xFF111111);
        root.addView(screenView,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bar = new LinearLayout(this);
        Button back=button("← Back"), home=button("⌂ Home"), disconnect=button("⛔ Uzish");
        Button recents=button("▣ Recent");
        bar.addView(back,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(home,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(recents,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(disconnect,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(bar);
        back.setOnClickListener(v -> send("BACK"));
        home.setOnClickListener(v -> send("HOME"));
        recents.setOnClickListener(v -> send("RECENTS"));
        disconnect.setOnClickListener(v -> closeConnection());
        screenView.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (!connected) return false;
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getX(); downY = e.getY(); downAt = System.currentTimeMillis();
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dx=e.getX()-downX, dy=e.getY()-downY;
                    float[] p1 = viewToImageNormalized(v, downX, downY);
                    float x=p1[0], y=p1[1];
                    if (Math.abs(dx)>40 || Math.abs(dy)>40) {
                        float[] p2 = viewToImageNormalized(v, e.getX(), e.getY());
                        send("SWIPE|"+x+"|"+y+"|"+p2[0]+"|"+p2[1]);
                    } else {
                        send("TOUCH|"+x+"|"+y+"|CLICK");
                    }
                    return true;
                }
                return true;
            }
        });
    }

    private float[] viewToImageNormalized(View v, float vx, float vy) {
        if (remoteImageWidth <= 0 || remoteImageHeight <= 0) {
            return new float[]{Math.max(0f, Math.min(1f, vx / Math.max(1f, v.getWidth()))), Math.max(0f, Math.min(1f, vy / Math.max(1f, v.getHeight())))};
        }
        float vw=v.getWidth(), vh=v.getHeight();
        float scale=Math.min(vw/remoteImageWidth, vh/remoteImageHeight);
        float dw=remoteImageWidth*scale, dh=remoteImageHeight*scale;
        float left=(vw-dw)/2f, top=(vh-dh)/2f;
        float x=(vx-left)/dw, y=(vy-top)/dh;
        return new float[]{Math.max(0f,Math.min(1f,x)),Math.max(0f,Math.min(1f,y))};
    }

    private void receiveFrames() {
        try {
            while(connected) {
                int n=input.readInt();
                if(n<=0 || n>2_000_000) throw new IOException("Noto‘g‘ri frame");
                byte[] data=new byte[n]; input.readFully(data);
                Bitmap bm=android.graphics.BitmapFactory.decodeByteArray(data,0,n);
                if(bm==null) throw new IOException("JPEG decode failed: "+n+" bytes");
                receivedFrames++;
                remoteImageWidth=bm.getWidth();
                remoteImageHeight=bm.getHeight();
                final Bitmap frame=bm;
                final long count=receivedFrames;
                runOnUiThread(() -> {
                    if(screenView!=null) {
                        screenView.setImageBitmap(frame);
                        if(status!=null) status.setText("🟢 Ulangan • FRAME: "+count+" • "+n+" bytes");
                    }
                });
            }
        } catch(Exception e) {
            connected=false;
            runOnUiThread(() -> { if(status!=null) status.setText("Ulanish uzildi: frame qabul qilish to‘xtadi."); });
        }
    }

    private synchronized void send(String s) {
        if(output==null) return;
        try { output.writeUTF(s); output.flush(); } catch(Exception ignored) {}
    }

    private void closeConnection() {
        connected=false;
        try { if(socket!=null) socket.close(); } catch(Exception ignored) {}
        showController();
    }

    @Override protected void onResume() {
        super.onResume();
        checkPendingApproval();
    }

    private void checkPendingApproval() {
        String ip = getSharedPreferences("auth",0).getString("pending_ip","");
        if (ip == null || ip.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("Yangi boshqaruvchi")
                .setMessage(ip + " ushbu telefonni boshqarishga ruxsat so‘radi. Faqat o‘zingiz ishonadigan qurilma bo‘lsa, doim ruxsat bering.")
                .setPositiveButton("Doim ruxsat berish", (d,w) -> {
                    getSharedPreferences("auth",0).edit()
                            .putString("allowed", ip)
                            .remove("pending_ip").apply();
                    Toast.makeText(this,"Ruxsat berildi: "+ip,Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Rad etish", (d,w) ->
                        getSharedPreferences("auth",0).edit().remove("pending_ip").apply())
                .show();
    }

    @Override protected void onDestroy() {
        connected=false;
        try { if(socket!=null) socket.close(); } catch(Exception ignored) {}
        pool.shutdownNow();
        super.onDestroy();
    }
}
