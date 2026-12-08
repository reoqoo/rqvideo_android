package com.gw.cp_msg.impl

import android.app.ActivityManager
import androidx.lifecycle.LifecycleOwner
import com.gw.cp_msg.api.kapi.IDevShareApi
import com.gw_reoqoo.component_family.api.interfaces.IShareDeviceApi
import com.gw_reoqoo.lib_http.RespResult
import com.gwell.loglibs.GwellLogUtils
import com.jwkj.base_lifecycle.activity_lifecycle.ActivityLifecycleManager
import com.therouter.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.text.isNullOrEmpty

@Singleton
class DevShareApiImpl @Inject constructor(
    val devShareParseImpl: DevShareParseImpl,
    val shareDevApi: IShareDeviceApi
) : IDevShareApi {

    companion object {
        private const val TAG = "DevShareApiImpl"

        /**
         * 无效的分享链接
         */
        private const val SHARE_URL_INVALID = -100001

        /**
         * 分享参数异常
         */
        private const val SHARE_PARAMS_INVALID = -100002

    }

    override suspend fun openInviteUrl(inviteUrl: String) {
        GwellLogUtils.i(TAG, "openInviteUrl $inviteUrl")
        devShareParseImpl.devShareMsg(inviteUrl)?.run {
            val inviteCode = this["inviteCode"]
            val deviceID = this["deviceID"]
            val sharerName = this["sharerName"]
            if (inviteCode.isNullOrEmpty() || deviceID.isNullOrEmpty()) {
                GwellLogUtils.e(
                    TAG,
                    "devShare fail, inviteCode $inviteCode, deviceID $deviceID is null"
                )
                return@run
            }
            val topActivity = ActivityLifecycleManager.getResumeActivity()
            if (topActivity == null) {
                GwellLogUtils.e(TAG, "devShare fail, topActivity is null")
                return@run
            }
            MainScope().launch(Dispatchers.Main) {
                val dialogOwner = topActivity as LifecycleOwner
                shareDevApi.showShareDetailDialog(
                    owner = dialogOwner,
                    inviteToken = inviteCode,
                    deviceId = deviceID,
                    sharerName = sharerName,
                    onClickAccept = {}
                )
            }
        }
    }

    override suspend fun acceptShareDeviceByUrl(inviteUrl: String): RespResult<Unit> {
        GwellLogUtils.i(TAG, "acceptShareDeviceByUrl $inviteUrl")
        val params = devShareParseImpl.devShareMsg(inviteUrl)
        if (params.isNullOrEmpty()) {
            GwellLogUtils.e(TAG, "Parameter parsing failed: $params")
            return RespResult.ServerError(SHARE_URL_INVALID, "分享链接无效")
        }
        GwellLogUtils.i(TAG, "params=$params")
        val inviteCode = params["inviteCode"]
        val deviceID = params["deviceID"]
        if (inviteCode.isNullOrEmpty() || deviceID.isNullOrEmpty()) {
            GwellLogUtils.e(
                TAG,
                "devShare fail, inviteCode $inviteCode, deviceID $deviceID is null"
            )
            return RespResult.ServerError(SHARE_PARAMS_INVALID, "分享参数异常")
        }
        return shareDevApi.acceptShareDevice(inviteCode, deviceID)
    }

    override suspend fun rejectShareDeviceByUrl(inviteUrl: String): RespResult<Unit> {
        GwellLogUtils.i(TAG, "rejectShareDeviceByUrl $inviteUrl")
        val params = devShareParseImpl.devShareMsg(inviteUrl)
        if (params.isNullOrEmpty()) {
            GwellLogUtils.e(TAG, "Parameter parsing failed: $params")
            return RespResult.ServerError(SHARE_URL_INVALID, "分享链接无效")
        }
        val inviteCode = params["inviteCode"]
        val deviceID = params["deviceID"]
        if (inviteCode.isNullOrEmpty() || deviceID.isNullOrEmpty()) {
            GwellLogUtils.e(
                TAG,
                "devShare fail, inviteCode $inviteCode, deviceID $deviceID is null"
            )
            return RespResult.ServerError(SHARE_PARAMS_INVALID, "分享参数异常")
        }
        return shareDevApi.rejectShareDevice(deviceID, inviteCode)
    }

}
