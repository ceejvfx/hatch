package com.cjd.spaceextract;

import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

/**
 * Hand-written parcelable matching PrivPipeEnds.aidl: the two pipe
 * ends of one {@link PrivProtocol} conversation. From the app's
 * point of view, {@code readEnd} carries the helper's answers and
 * {@code writeEnd} takes the app's requests.
 */
public final class PrivPipeEnds implements Parcelable {

    public ParcelFileDescriptor readEnd;
    public ParcelFileDescriptor writeEnd;

    public PrivPipeEnds() {
    }

    public PrivPipeEnds(ParcelFileDescriptor readEnd, ParcelFileDescriptor writeEnd) {
        this.readEnd = readEnd;
        this.writeEnd = writeEnd;
    }

    private PrivPipeEnds(Parcel in) {
        readEnd = in.readParcelable(ParcelFileDescriptor.class.getClassLoader());
        writeEnd = in.readParcelable(ParcelFileDescriptor.class.getClassLoader());
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeParcelable(readEnd, flags);
        dest.writeParcelable(writeEnd, flags);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<PrivPipeEnds> CREATOR = new Creator<PrivPipeEnds>() {
        @Override
        public PrivPipeEnds createFromParcel(Parcel in) {
            return new PrivPipeEnds(in);
        }

        @Override
        public PrivPipeEnds[] newArray(int size) {
            return new PrivPipeEnds[size];
        }
    };
}
