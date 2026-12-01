package org.microg.gms.rcs;

interface IRcsService {
    boolean isRcsServiceAvailable();
    void deleteThread(int threadId);
    int getMessageCount(int rcsThreadId);
}
