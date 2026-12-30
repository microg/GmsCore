/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.gms.cast;

import android.net.Uri;

import com.google.android.gms.common.images.WebImage;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@PublicApi
public class ApplicationMetadata extends AutoSafeParcelable {

    @Field(2)
    public String applicationId;
    @Field(3)
    public String name;
    @Field(value = 4, subClass = WebImage.class)
    public List<WebImage> images = new ArrayList<>();
    @Field(value = 5, subClass = String.class)
    public List<String> namespaces = new ArrayList<>();
    @Field(6)
    public String senderAppIdentifier;
    @Field(7)
    public Uri senderAppLaunchUri;
    @Field(8)
    public String iconUrl;
    @Field(9)
    public String applicationType;

    public ApplicationMetadata() {
    }

    public String getApplicationId() {
        return applicationId;
    }

    public List<WebImage> getImages() {
        return images != null ? images : Collections.emptyList();
    }

    public String getName() {
        return name;
    }

    public String getSenderAppIdentifier() {
        return senderAppIdentifier;
    }

    public Uri getSenderAppLaunchUri() {
        return senderAppLaunchUri;
    }

    public String getIconUrl() {
        return iconUrl;
    }

    public List<String> getSupportedNamespaces() {
        return namespaces != null ? Collections.unmodifiableList(namespaces) : Collections.emptyList();
    }

    public boolean isNamespaceSupported(String namespace) {
        return namespaces != null && namespaces.contains(namespace);
    }

    public boolean areNamespacesSupported(List<String> requiredNamespaces) {
        return namespaces != null && requiredNamespaces != null && namespaces.containsAll(requiredNamespaces);
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (!(obj instanceof ApplicationMetadata)) return false;
        ApplicationMetadata other = (ApplicationMetadata) obj;
        return Objects.equals(applicationId, other.applicationId)
                && Objects.equals(name, other.name)
                && Objects.equals(images, other.images)
                && Objects.equals(namespaces, other.namespaces)
                && Objects.equals(senderAppIdentifier, other.senderAppIdentifier)
                && Objects.equals(senderAppLaunchUri, other.senderAppLaunchUri)
                && Objects.equals(iconUrl, other.iconUrl);
    }

    @Override
    public int hashCode() {
        return Objects.hash(applicationId, name, images, namespaces, senderAppIdentifier, senderAppLaunchUri);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("ApplicationMetadata{");
        sb.append("applicationId='").append(applicationId).append("'");
        sb.append(", name='").append(name).append("'");
        if (images != null) {
            sb.append(", images=").append(images);
        }
        if (namespaces != null) {
            sb.append(", namespaces=").append(namespaces);
        }
        sb.append(", senderAppIdentifier='").append(senderAppIdentifier).append("'");
        if (senderAppLaunchUri != null) {
            sb.append(", senderAppLaunchUri='").append(senderAppLaunchUri).append("'");
        }
        sb.append('}');
        return sb.toString();
    }

    public static final Creator<ApplicationMetadata> CREATOR = new AutoCreator<>(ApplicationMetadata.class);
}
