package org.microg.gms.rcs;

import java.util.List;

interface IRcsService {
    boolean isRcsServiceAvailable();
    void deleteThread(int threadId);
    int getMessageCount(int rcsThreadId);
    String getRegistrationId();
    int getProvisioningStatus();
    void registerProvisioningCallback(in IRcsServiceCallback callback);
    void unregisterProvisioningCallback(in IRcsServiceCallback callback);
    boolean isRcsCapable();
    void sendMessage(int threadId, String message);
    void markMessageAsRead(int messageId);
    void startTyping(int threadId);
    void stopTyping(int threadId);
    void fetchMessageHistory(int threadId, int limit);
    void createGroup(String name, in List<String> participants);
    void addParticipant(int groupId, String participant);
    void removeParticipant(int groupId, String participant);
    void setGroupName(int groupId, String name);
    void leaveGroup(int groupId);
    void downloadAttachment(String attachmentUrl);
    void sendAttachment(int threadId, String filePath);
}
