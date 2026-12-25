package com.google.android.gms.constellation.internal;

import android.os.Bundle;
import com.google.android.gms.constellation.GetIidTokenRequest;
import com.google.android.gms.constellation.VerifyPhoneNumberRequest;
import com.google.android.gms.constellation.internal.IConstellationCallbacks;

interface IConstellationApiService {
    void verifyPhoneNumberSingleUse(IConstellationCallbacks callbacks, in Bundle params) = 0;
    void verifyPhoneNumber(IConstellationCallbacks callbacks, in Bundle params) = 1;
    void verifyPhoneNumberWithRequest(IConstellationCallbacks callbacks, in VerifyPhoneNumberRequest request) = 2;
    void getIidToken(IConstellationCallbacks callbacks, in GetIidTokenRequest request) = 3;
}
