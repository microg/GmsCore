/* 
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang.impl.deeplink

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity

/**
 * Deep link handler para o fluxo de "device phone verification" do Google
 * (https://accounts.google.com/devicephoneverification/begin).
 *
 * Implementação de segurança:
 * - Allowlist estrita de scheme/host/path.
 * - Nenhum parâmetro de query é logado (pode conter PII/tokens).
 * - Sem WebView / navegação web aberta.
 * - Processo isolado (:ui), singleTask, fora de recents.
 */
class DeepLinkActivity : AppCompatActivity() {

    private companion object {
        private const val TAG = "RcsDevicePhoneDL"
        private const val ALLOWED_HOST = "accounts.google.com"
        private const val ALLOWED_SCHEME = "https"
        private const val ALLOWED_PATH_PREFIX = "/devicephoneverification/begin"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!acceptDeepLink(intent)) {
            finish()
            return
        }
        // Resposta simulada de "device check aprovado" para não travar o cadastro.
        // Não expomos dados reais nem iniciamos navegação web.
        setResult(Activity.RESULT_OK)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!acceptDeepLink(intent)) {
            finish()
        }
    }

    private fun acceptDeepLink(intent: Intent?): Boolean {
        val action = intent?.action
        val data = intent?.data
        if (action != Intent.ACTION_VIEW || data == null) {
            Log.d(TAG, "Rejecting deep link: missing action or data")
            return false
        }
        if (ALLOWED_SCHEME != data.scheme) {
            Log.d(TAG, "Rejecting deep link: invalid scheme")
            return false
        }
        if (!ALLOWED_HOST.equals(data.host, ignoreCase = true)) {
            Log.d(TAG, "Rejecting deep link: invalid host")
            return false
        }
        val path = data.path ?: ""
        if (!path.startsWith(ALLOWED_PATH_PREFIX)) {
            Log.d(TAG, "Rejecting deep link: invalid path")
            return false
        }
        // Log somente o path fixo — NUNCA loga query parameters (PII/tokens).
        Log.d(TAG, "Accepted device phone verification deep link: $ALLOWED_PATH_PREFIX")
        return true
    }
}