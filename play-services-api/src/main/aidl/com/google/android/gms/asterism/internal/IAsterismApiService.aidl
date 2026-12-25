package com.google.android.gms.asterism.internal;

import com.google.android.gms.asterism.GetAsterismConsentRequest;
import com.google.android.gms.asterism.SetAsterismConsentRequest;
import com.google.android.gms.asterism.internal.IAsterismCallbacks;

interface IAsterismApiService {
    void getAsterismConsent(IAsterismCallbacks callbacks, in GetAsterismConsentRequest request) = 0;
    void setAsterismConsent(IAsterismCallbacks callbacks, in SetAsterismConsentRequest request) = 1;
}
