package com.google.android.gms.constellation.internal;

import com.google.android.gms.common.api.Status;
import com.google.android.gms.constellation.GetIidTokenResponse;
import com.google.android.gms.constellation.PhoneNumberInfo;
import com.google.android.gms.constellation.VerifyPhoneNumberResponse;

interface IConstellationCallbacks {
    oneway void onPhoneNumberVerified(in Status status, in List<PhoneNumberInfo> phoneNumberInfos) = 0;
    oneway void onVerifyPhoneNumberResponse(in Status status, in VerifyPhoneNumberResponse response) = 1;
    oneway void onIidTokenGenerated(in Status status, in GetIidTokenResponse response) = 2;
}
