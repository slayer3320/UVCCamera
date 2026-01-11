package com.serenegiant.encoder;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;

public abstract class MediaEncoder implements Runnable
{
    private static final String TAG = "MediaEncoder";

    protected static final int TIMEOUT_USEC = 10000;

    public interface MediaEncoderListener
    {
        void onPrepared(MediaEncoder encoder);
        void onStopped(MediaEncoder encoder);
    }

    protected final Object mSync = new Object();
    protected volatile boolean mIsCapturing;
    private int mRequestDrain;
    protected volatile boolean mRequestStop;
    protected boolean mIsEOS;
    protected boolean mMuxerStarted;
    protected int mTrackIndex;
    protected MediaCodec mMediaCodec;
    protected final WeakReference<MediaMuxerWrapper> mWeakMuxer;
    private MediaCodec.BufferInfo mBufferInfo;
    protected final MediaEncoderListener mListener;

    public MediaEncoder(final MediaMuxerWrapper muxer, final MediaEncoderListener listener)
    {
        if (listener == null) throw new NullPointerException("MediaEncoderListener is null");
        if (muxer == null) throw new NullPointerException("MediaMuxerWrapper is null");
        mWeakMuxer = new WeakReference<>(muxer);
        muxer.addEncoder(this);
        mListener = listener;
        synchronized (mSync)
        {
            mBufferInfo = new MediaCodec.BufferInfo();
            new Thread(this, getClass().getSimpleName()).start();
            try
            {
                mSync.wait();
            }
            catch (final InterruptedException e)
            {
            }
        }
    }

    public String getOutputPath()
    {
        final MediaMuxerWrapper muxer = mWeakMuxer.get();
        return muxer != null ? muxer.getOutputPath() : null;
    }

    public boolean frameAvailableSoon()
    {
        synchronized (mSync)
        {
            if (!mIsCapturing || mRequestStop)
            {
                return false;
            }
            mRequestDrain++;
            mSync.notifyAll();
        }
        return true;
    }

    @Override
    public void run()
    {
        synchronized (mSync)
        {
            mRequestStop = false;
            mRequestDrain = 0;
            mSync.notify();
        }
        boolean localRequestStop;
        boolean localRequestDrain;
        while (true)
        {
            synchronized (mSync)
            {
                localRequestStop = mRequestStop;
                localRequestDrain = (mRequestDrain > 0);
                if (localRequestDrain)
                    mRequestDrain--;
            }
            if (localRequestStop)
            {
                drain();
                signalEndOfInputStream();
                drain();
                release();
                break;
            }
            if (localRequestDrain)
            {
                drain();
            }
            else
            {
                synchronized (mSync)
                {
                    try
                    {
                        mSync.wait();
                    }
                    catch (final InterruptedException e)
                    {
                        break;
                    }
                }
            }
        }
        synchronized (mSync)
        {
            mRequestStop = true;
            mIsCapturing = false;
        }
    }

    abstract void prepare() throws IOException;

    void startRecording()
    {
        synchronized (mSync)
        {
            mIsCapturing = true;
            mRequestStop = false;
            mSync.notifyAll();
        }
    }

    void stopRecording()
    {
        synchronized (mSync)
        {
            if (!mIsCapturing || mRequestStop)
            {
                return;
            }
            mRequestStop = true;
            mSync.notifyAll();
        }
    }

    protected void release()
    {
        try
        {
            mListener.onStopped(this);
        }
        catch (final Exception e)
        {
            Log.e(TAG, "failed onStopped", e);
        }
        mIsCapturing = false;
        if (mMediaCodec != null)
        {
            try
            {
                mMediaCodec.stop();
                mMediaCodec.release();
                mMediaCodec = null;
            }
            catch (final Exception e)
            {
                Log.e(TAG, "failed releasing MediaCodec", e);
            }
        }
        if (mMuxerStarted)
        {
            final MediaMuxerWrapper muxer = mWeakMuxer.get();
            if (muxer != null)
            {
                try
                {
                    muxer.stop();
                }
                catch (final Exception e)
                {
                    Log.e(TAG, "failed stopping muxer", e);
                }
            }
        }
        mBufferInfo = null;
    }

    protected void signalEndOfInputStream()
    {
        encode((byte[])null, 0, getPTSUs());
    }

    @SuppressWarnings("deprecation")
    protected void encode(final byte[] buffer, final int length, final long presentationTimeUs)
    {
        if (!mIsCapturing) return;
        int ix = 0, sz;
        final ByteBuffer[] inputBuffers = mMediaCodec.getInputBuffers();
        while (mIsCapturing && ix < length)
        {
            final int inputBufferIndex = mMediaCodec.dequeueInputBuffer(TIMEOUT_USEC);
            if (inputBufferIndex >= 0)
            {
                final ByteBuffer inputBuffer = inputBuffers[inputBufferIndex];
                inputBuffer.clear();
                sz = inputBuffer.remaining();
                sz = (ix + sz < length) ? sz : length - ix;
                if (sz > 0 && (buffer != null))
                {
                    inputBuffer.put(buffer, ix, sz);
                }
                ix += sz;
                if (length <= 0)
                {
                    mIsEOS = true;
                    mMediaCodec.queueInputBuffer(inputBufferIndex, 0, 0,
                        presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                else
                {
                    mMediaCodec.queueInputBuffer(inputBufferIndex, 0, sz,
                        presentationTimeUs, 0);
                }
            }
            else if (inputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
            }
        }
    }

    @SuppressWarnings("deprecation")
    protected void encode(final ByteBuffer buffer, final int length, final long presentationTimeUs)
    {
        if (!mIsCapturing) return;
        int ix = 0, sz;
        final ByteBuffer[] inputBuffers = mMediaCodec.getInputBuffers();
        while (mIsCapturing && ix < length)
        {
            final int inputBufferIndex = mMediaCodec.dequeueInputBuffer(TIMEOUT_USEC);
            if (inputBufferIndex >= 0)
            {
                final ByteBuffer inputBuffer = inputBuffers[inputBufferIndex];
                inputBuffer.clear();
                sz = inputBuffer.remaining();
                sz = (ix + sz < length) ? sz : length - ix;
                if (sz > 0 && (buffer != null))
                {
                    buffer.position(ix + sz);
                    buffer.flip();
                    inputBuffer.put(buffer);
                }
                ix += sz;
                if (length <= 0)
                {
                    mIsEOS = true;
                    mMediaCodec.queueInputBuffer(inputBufferIndex, 0, 0,
                        presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                else
                {
                    mMediaCodec.queueInputBuffer(inputBufferIndex, 0, sz,
                        presentationTimeUs, 0);
                }
            }
            else if (inputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
            }
        }
    }

    @SuppressWarnings("deprecation")
    protected void drain()
    {
        if (mMediaCodec == null) return;
        ByteBuffer[] encoderOutputBuffers = mMediaCodec.getOutputBuffers();
        int encoderStatus, count = 0;
        final MediaMuxerWrapper muxer = mWeakMuxer.get();
        if (muxer == null)
        {
            Log.w(TAG, "muxer is unexpectedly null");
            return;
        }
LOOP:   while (mIsCapturing)
        {
            encoderStatus = mMediaCodec.dequeueOutputBuffer(mBufferInfo, TIMEOUT_USEC);
            if (encoderStatus == MediaCodec.INFO_TRY_AGAIN_LATER)
            {
                if (!mIsEOS)
                {
                    if (++count > 5)
                        break LOOP;
                }
            }
            else if (encoderStatus == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED)
            {
                encoderOutputBuffers = mMediaCodec.getOutputBuffers();
            }
            else if (encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)
            {
                if (mMuxerStarted)
                {
                    throw new RuntimeException("format changed twice");
                }
                final MediaFormat format = mMediaCodec.getOutputFormat();
                mTrackIndex = muxer.addTrack(format);
                mMuxerStarted = true;
                if (!muxer.start())
                {
                    synchronized (muxer)
                    {
                        while (!muxer.isStarted())
                        try
                        {
                            muxer.wait(100);
                        }
                        catch (final InterruptedException e)
                        {
                            break LOOP;
                        }
                    }
                }
            }
            else if (encoderStatus < 0)
            {
            }
            else
            {
                final ByteBuffer encodedData = encoderOutputBuffers[encoderStatus];
                if (encodedData == null)
                {
                    throw new RuntimeException("encoderOutputBuffer " + encoderStatus + " was null");
                }
                if ((mBufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0)
                {
                    mBufferInfo.size = 0;
                }

                if (mBufferInfo.size != 0)
                {
                    count = 0;
                    if (!mMuxerStarted)
                    {
                        throw new RuntimeException("drain:muxer hasn't started");
                    }
                    mBufferInfo.presentationTimeUs = getPTSUs();
                    muxer.writeSampleData(mTrackIndex, encodedData, mBufferInfo);
                    prevOutputPTSUs = mBufferInfo.presentationTimeUs;
                }
                mMediaCodec.releaseOutputBuffer(encoderStatus, false);
                if ((mBufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                {
                    mMuxerStarted = mIsCapturing = false;
                    break;
                }
            }
        }
    }

    private long prevOutputPTSUs = 0;
    
    protected long getPTSUs()
    {
        long result = System.nanoTime() / 1000L;
        if (result < prevOutputPTSUs)
            result = (prevOutputPTSUs - result) + result;
        return result;
    }
}
