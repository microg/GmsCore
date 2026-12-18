package org.microg.gms.rcs;

interface IRcsServiceCallback {
    void onProvisioningStatusChanged(int status);
    void onRegistrationIdChanged(String registrationId);
    void onRcsCapabilityChanged(boolean capable);
    void onMessageReceived(int threadId, String message, long timestamp);
    void onMessageSent(int messageId, int status);
    void onMessageRead(int messageId);
    void onTypingStarted(int threadId, String participant);
    void onTypingStopped(int threadId, String participant);
    void onGroupCreated(int groupId, String name);
    void onGroupUpdated(int groupId, String name);
    void onParticipantAdded(int groupId, String participant);
    void onParticipantRemoved(int groupId, String participant);
    void onAttachmentDownloaded(String attachmentUrl, String localPath);
}