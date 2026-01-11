package com.serenegiant.uvcrecorder;

import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;

import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

public class UVCRecorderBridge
{
    private static final String TAG = "UVCRecorderBridge";
    
    private static final SparseArray<FrameRecorder> sRecorders = new SparseArray<>();
    
    private static Handler sMainHandler = new Handler(Looper.getMainLooper());
    
    private static String sUnityGameObjectName = null;
    
    private static final AtomicInteger sRecordingCount = new AtomicInteger(0);
    
    private static final SparseArray<ByteBuffer> sFrameBuffers = new SparseArray<>();
    
    public static void initialize(String gameObjectName)
    {
        sUnityGameObjectName = gameObjectName;
    }
    
    public static String startRecording(int deviceId, int width, int height,
                                        int frameRate, int bitRate, 
                                        boolean recordAudio, String outputPath)
    {
        synchronized (sRecorders)
        {
            FrameRecorder existing = sRecorders.get(deviceId);
            if (existing != null && existing.isRecording())
            {
                return existing.getOutputPath();
            }
            
            if (outputPath == null || outputPath.isEmpty())
            {
                outputPath = generateOutputPath(deviceId);
            }
            
            FrameRecorder recorder = new FrameRecorder(
                width, height, frameRate, bitRate, recordAudio);
            
            final int finalDeviceId = deviceId;
            recorder.setRecordingListener(new FrameRecorder.RecordingListener()
            {
                @Override
                public void onRecordingStarted(String path)
                {
                    sRecordingCount.incrementAndGet();
                    sendCallback("OnRecordingStarted", finalDeviceId + "," + path);
                }
                
                @Override
                public void onRecordingStopped(String path)
                {
                    sRecordingCount.decrementAndGet();
                    sendCallback("OnRecordingStopped", finalDeviceId + "," + path);
                }
                
                @Override
                public void onRecordingError(String error)
                {
                    sendCallback("OnRecordingError", finalDeviceId + "," + error);
                }
                
                @Override
                public void onFrameRecorded(long frameCount, long timestampUs)
                {
                    sendCallback("OnFrameRecorded", finalDeviceId + "," + frameCount + "," + timestampUs);
                }
            });
            
            if (recorder.startRecording(outputPath))
            {
                sRecorders.put(deviceId, recorder);
                
                int bufferSize = width * height * 3 / 2;
                sFrameBuffers.put(deviceId, ByteBuffer.allocateDirect(bufferSize));

                return outputPath;
            }
            else
            {
                recorder.release();
                return null;
            }
        }
    }
    
    public static String startRecording(int deviceId, int width, int height)
    {
        return startRecording(deviceId, width, height, 30, 0, false, null);
    }
    
    public static boolean feedFrame(int deviceId, byte[] frameData)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            if (recorder == null)
            {
                return false;
            }
            if (!recorder.isRecording())
            {
                return false;
            }
            
            recorder.feedFrame(frameData, frameData.length);
            return true;
        }
    }
    
    public static boolean feedFrameBuffer(int deviceId, ByteBuffer frameBuffer)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            if (recorder == null || !recorder.isRecording())
            {
                return false;
            }
            
            recorder.feedFrame(frameBuffer);
            return true;
        }
    }
    
    public static boolean stopRecording(int deviceId)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            if (recorder == null)
            {
                Log.w(TAG, "No recorder found for device: " + deviceId);
                return false;
            }
            
            recorder.stopRecording();
            sRecorders.remove(deviceId);
            sFrameBuffers.remove(deviceId);
            return true;
        }
    }
    
    public static boolean isRecording(int deviceId)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            return recorder != null && recorder.isRecording();
        }
    }
    
    public static long getFrameCount(int deviceId)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            return recorder != null ? recorder.getFrameCount() : -1;
        }
    }
    
    public static String getOutputPath(int deviceId)
    {
        synchronized (sRecorders)
        {
            FrameRecorder recorder = sRecorders.get(deviceId);
            return recorder != null ? recorder.getOutputPath() : null;
        }
    }
    
    public static int getActiveRecordingCount()
    {
        return sRecordingCount.get();
    }
    
    public static void stopAllRecordings()
    {
        synchronized (sRecorders)
        {
            for (int i = 0; i < sRecorders.size(); i++)
            {
                FrameRecorder recorder = sRecorders.valueAt(i);
                if (recorder != null && recorder.isRecording())
                {
                    recorder.stopRecording();
                }
            }
            sRecorders.clear();
            sFrameBuffers.clear();
        }
    }
    
    public static void releaseAll()
    {
        stopAllRecordings();
    }
    
    private static String generateOutputPath(int deviceId)
    {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_MOVIES), "UVCRecorder");
        if (!dir.exists())
        {
            dir.mkdirs();
        }
        
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        String timestamp = sdf.format(new Date());
        String filename = String.format(Locale.US, "UVC_%d_%s.mp4", deviceId, timestamp);
        
        return new File(dir, filename).getAbsolutePath();
    }
    
    private static void sendCallback(final String methodName, final String message)
    {
        if (sUnityGameObjectName == null || sUnityGameObjectName.isEmpty())
        {
            return;
        }
        
        sMainHandler.post(new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    Class<?> unityPlayerClass = Class.forName("com.unity3d.player.UnityPlayer");
                    java.lang.reflect.Method method = unityPlayerClass.getMethod(
                        "UnitySendMessage", String.class, String.class, String.class);
                    method.invoke(null, sUnityGameObjectName, methodName, message);
                }
                catch (Exception e)
                {
                    Log.e(TAG, "Failed to send callback to Unity: " + e.getMessage());
                }
            }
        });
    }
    
    public static String getDefaultRecordingDirectory()
    {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_MOVIES), "UVCRecorder");
        return dir.getAbsolutePath();
    }
    
    public static boolean isExternalStorageWritable()
    {
        String state = Environment.getExternalStorageState();
        return Environment.MEDIA_MOUNTED.equals(state);
    }
    
    @Deprecated
    public static void registerCamera(int deviceId, long cameraPtr)
    {
        Log.w(TAG, "registerCamera is deprecated - use feedFrame() instead");
    }
    
    @Deprecated
    public static void registerCameraInstance(int deviceId, Object camera)
    {
        Log.w(TAG, "registerCameraInstance is deprecated - use feedFrame() instead");
    }
    
    @Deprecated
    public static void unregisterCamera(int deviceId)
    {
        Log.w(TAG, "unregisterCamera is deprecated");
    }
}
