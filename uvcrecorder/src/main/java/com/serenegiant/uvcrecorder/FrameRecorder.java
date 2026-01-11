package com.serenegiant.uvcrecorder;

import android.util.Log;

import com.serenegiant.encoder.MediaAudioEncoder;
import com.serenegiant.encoder.MediaEncoder;
import com.serenegiant.encoder.MediaMuxerWrapper;
import com.serenegiant.encoder.MediaVideoBufferEncoder;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public class FrameRecorder
{
    private static final String TAG = "FrameRecorder";

    public interface RecordingListener
    {
        void onRecordingStarted(String outputPath);
        void onRecordingStopped(String outputPath);
        void onRecordingError(String error);
        void onFrameRecorded(long frameCount, long timestampUs);
    }

    private final int mWidth;
    private final int mHeight;
    private final int mFrameRate;
    private final int mBitRate;
    private final boolean mRecordAudio;

    private MediaMuxerWrapper mMuxer;
    private MediaVideoBufferEncoder mVideoEncoder;
    private RecordingListener mListener;
    
    private final AtomicBoolean mIsRecording = new AtomicBoolean(false);
    private volatile long mFrameCount = 0;
    private String mOutputPath;

    public FrameRecorder(int width, int height)
    {
        this(width, height, 30, 0, false);
    }

    public FrameRecorder(int width, int height, int frameRate, int bitRate, boolean recordAudio)
    {
        mWidth = width;
        mHeight = height;
        mFrameRate = frameRate;
        mBitRate = bitRate;
        mRecordAudio = recordAudio;
    }

    public void setRecordingListener(RecordingListener listener)
    {
        mListener = listener;
    }

    public boolean isRecording()
    {
        return mIsRecording.get();
    }

    public long getFrameCount()
    {
        return mFrameCount;
    }

    public String getOutputPath()
    {
        return mOutputPath;
    }

    public int getWidth()
    {
        return mWidth;
    }

    public int getHeight()
    {
        return mHeight;
    }

    public boolean startRecording(String outputPath)
    {
        if (mIsRecording.get())
        {
            Log.w(TAG, "Already recording");
            return false;
        }

        try
        {
            mOutputPath = outputPath;
            mFrameCount = 0;
            
            mMuxer = new MediaMuxerWrapper(outputPath);
            
            mVideoEncoder = new MediaVideoBufferEncoder(
                mMuxer, mWidth, mHeight, mFrameRate, mBitRate, mEncoderListener);
            
            if (mRecordAudio)
            {
                new MediaAudioEncoder(mMuxer, mEncoderListener, true);
            }
            
            mMuxer.prepare();
            mMuxer.startRecording();
            
            mIsRecording.set(true);
            
            if (mListener != null)
            {
                mListener.onRecordingStarted(outputPath);
            }
            
            Log.i(TAG, "Recording started: " + outputPath + 
                " (" + mWidth + "x" + mHeight + "@" + mFrameRate + "fps)");
            return true;
            
        }
        catch (IOException e)
        {
            Log.e(TAG, "Failed to start recording", e);
            if (mListener != null)
            {
                mListener.onRecordingError("Failed to start recording: " + e.getMessage());
            }
            cleanup();
            return false;
        }
    }

    public void feedFrame(ByteBuffer frame)
    {
        if (!mIsRecording.get())
        {
            return;
        }
        if (mVideoEncoder == null)
        {
            return;
        }
        
        try
        {
            mVideoEncoder.frameAvailableSoon();
            mVideoEncoder.encode(frame);
            
            mFrameCount++;
            
            if (mFrameCount == 1)
            {
                Log.i(TAG, "First frame received, size=" + frame.capacity());
            }
            
            if (mListener != null && mFrameCount % 30 == 0)
            {
                mListener.onFrameRecorded(mFrameCount, System.nanoTime() / 1000);
            }
        }
        catch (Exception e)
        {
            Log.e(TAG, "Error encoding frame", e);
        }
    }

    public void feedFrame(byte[] data, int length)
    {
        if (!mIsRecording.get())
        {
            return;
        }
        if (mVideoEncoder == null)
        {
            return;
        }
        
        try
        {
            mVideoEncoder.frameAvailableSoon();
            mVideoEncoder.encode(data, length);
            
            mFrameCount++;
            
            if (mFrameCount == 1)
            {
                Log.i(TAG, "First frame received (byte[]), length=" + length);
            }
            
            if (mListener != null && mFrameCount % 30 == 0)
            {
                mListener.onFrameRecorded(mFrameCount, System.nanoTime() / 1000);
            }
        }
        catch (Exception e)
        {
            Log.e(TAG, "Error encoding frame: " + e.getMessage(), e);
        }
    }

    public void feedFrame(byte[] data)
    {
        feedFrame(data, data.length);
    }

    public void stopRecording()
    {
        if (!mIsRecording.get())
        {
            Log.w(TAG, "Not recording");
            return;
        }

        try
        {
            mIsRecording.set(false);
            
            if (mMuxer != null)
            {
                mMuxer.stopRecording();
            }
            
            if (mListener != null)
            {
                mListener.onRecordingStopped(mOutputPath);
            }
            
            Log.i(TAG, "Recording stopped: " + mOutputPath + 
                ", frames: " + mFrameCount);
                
        }
        catch (Exception e)
        {
            Log.e(TAG, "Error stopping recording", e);
            if (mListener != null)
            {
                mListener.onRecordingError("Error stopping recording: " + e.getMessage());
            }
        }
        finally
        {
            cleanup();
        }
    }

    public void release()
    {
        if (mIsRecording.get())
        {
            stopRecording();
        }
        cleanup();
    }

    private void cleanup()
    {
        mMuxer = null;
        mVideoEncoder = null;
    }

    private final MediaEncoder.MediaEncoderListener mEncoderListener = 
        new MediaEncoder.MediaEncoderListener()
        {
            @Override
            public void onPrepared(MediaEncoder encoder)
            {
            }

            @Override
            public void onStopped(MediaEncoder encoder)
            {
            }
        };
}
