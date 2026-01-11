package com.serenegiant.encoder;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.GregorianCalendar;
import java.util.Locale;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.text.TextUtils;
import android.util.Log;

public class MediaMuxerWrapper
{
    private static final String TAG = "MediaMuxerWrapper";

    private static final SimpleDateFormat mDateTimeFormat = new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US);

    private String mOutputPath;
    private final MediaMuxer mMediaMuxer;
    private int mEncoderCount, mStartedCount;
    private boolean mIsStarted;
    private MediaEncoder mVideoEncoder, mAudioEncoder;

    public MediaMuxerWrapper(String outputPath) throws IOException
    {
        if (TextUtils.isEmpty(outputPath))
        {
            throw new IllegalArgumentException("outputPath is empty");
        }
        mOutputPath = outputPath;
        
        File file = new File(outputPath);
        File parentDir = file.getParentFile();
        if (parentDir != null && !parentDir.exists())
        {
            parentDir.mkdirs();
        }
        
        mMediaMuxer = new MediaMuxer(mOutputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        mEncoderCount = mStartedCount = 0;
        mIsStarted = false;
    }

    public MediaMuxerWrapper(String dirPath, String ext) throws IOException
    {
        if (TextUtils.isEmpty(ext)) ext = ".mp4";
        
        File dir = new File(dirPath);
        if (!dir.exists())
        {
            dir.mkdirs();
        }
        
        if (dir.canWrite())
        {
            mOutputPath = new File(dir, getDateTimeString() + ext).toString();
        }
        else
        {
            throw new RuntimeException("Cannot write to directory: " + dirPath);
        }
        
        mMediaMuxer = new MediaMuxer(mOutputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        mEncoderCount = mStartedCount = 0;
        mIsStarted = false;
    }

    public String getOutputPath()
    {
        return mOutputPath;
    }

    public void prepare() throws IOException
    {
        if (mVideoEncoder != null)
            mVideoEncoder.prepare();
        if (mAudioEncoder != null)
            mAudioEncoder.prepare();
    }

    public void startRecording()
    {
        if (mVideoEncoder != null)
            mVideoEncoder.startRecording();
        if (mAudioEncoder != null)
            mAudioEncoder.startRecording();
    }

    public void stopRecording()
    {
        if (mVideoEncoder != null)
            mVideoEncoder.stopRecording();
        mVideoEncoder = null;
        if (mAudioEncoder != null)
            mAudioEncoder.stopRecording();
        mAudioEncoder = null;
    }

    public synchronized boolean isStarted()
    {
        return mIsStarted;
    }

    void addEncoder(final MediaEncoder encoder)
    {
        if (encoder instanceof MediaVideoBufferEncoder)
        {
            if (mVideoEncoder != null)
                throw new IllegalArgumentException("Video encoder already added.");
            mVideoEncoder = encoder;
        }
        else if (encoder instanceof MediaAudioEncoder)
        {
            if (mAudioEncoder != null)
                throw new IllegalArgumentException("Audio encoder already added.");
            mAudioEncoder = encoder;
        }
        else
        {
            throw new IllegalArgumentException("unsupported encoder");
        }
        mEncoderCount = (mVideoEncoder != null ? 1 : 0) + (mAudioEncoder != null ? 1 : 0);
    }

    synchronized boolean start()
    {
        mStartedCount++;
        if ((mEncoderCount > 0) && (mStartedCount == mEncoderCount))
        {
            mMediaMuxer.start();
            mIsStarted = true;
            notifyAll();
        }
        return mIsStarted;
    }

    synchronized void stop()
    {
        mStartedCount--;
        if ((mEncoderCount > 0) && (mStartedCount <= 0))
        {
            try
            {
                mMediaMuxer.stop();
                mMediaMuxer.release();
            }
            catch (final Exception e)
            {
                Log.w(TAG, e);
            }
            mIsStarted = false;
        }
    }

    synchronized int addTrack(final MediaFormat format)
    {
        if (mIsStarted)
            throw new IllegalStateException("muxer already started");
        final int trackIx = mMediaMuxer.addTrack(format);
        return trackIx;
    }

    synchronized void writeSampleData(final int trackIndex, final ByteBuffer byteBuf, final MediaCodec.BufferInfo bufferInfo)
    {
        if (mStartedCount > 0)
            mMediaMuxer.writeSampleData(trackIndex, byteBuf, bufferInfo);
    }

    private static String getDateTimeString()
    {
        final GregorianCalendar now = new GregorianCalendar();
        return mDateTimeFormat.format(now.getTime());
    }
}
