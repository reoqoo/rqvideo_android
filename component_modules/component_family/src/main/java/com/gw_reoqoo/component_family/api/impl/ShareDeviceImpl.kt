package com.gw_reoqoo.component_family.api.impl

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.LayoutInflater
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.lifecycleScope
import com.gw_reoqoo.component_family.api.interfaces.IShareDeviceApi
import com.gw_reoqoo.component_family.databinding.FamilyDialogDevShareDetailBinding
import com.gw_reoqoo.component_family.datasource.RemoteUserMsgDataSource
import com.gw_reoqoo.component_family.repository.UserMsgRepository
import com.gw.component_plugin_service.api.IPluginManager
import com.gw.cp_config.api.IAppConfigApi
import com.gw.cp_config.api.ProductImgType
import com.gw_reoqoo.lib_base_architecture.widget.LoadingDialog
import com.gw_reoqoo.lib_base_architecture.SingleLiveEvent
import com.gw_reoqoo.lib_http.ResponseNotSuccessException
import com.gw_reoqoo.lib_http.RespResult
import com.gw_reoqoo.lib_http.entities.DeviceShareDetail
import com.gw_reoqoo.lib_http.error.ResponseCode
import com.tencentcs.iotvideo.http.interceptor.flow.HttpAction
import com.gw_reoqoo.lib_utils.ktx.loadUrl
import com.gw_reoqoo.lib_utils.toast.IToast
import com.gw_reoqoo.lib_widget.dialog.comm_dialog.entity.CommDialogAction
import com.gw_reoqoo.lib_widget.dialog.comm_dialog.entity.CustomContent
import com.gw_reoqoo.lib_widget.dialog.comm_dialog.entity.TextContent
import com.gw_reoqoo.lib_widget.dialog.comm_dialog.ext.showCommDialog
import com.gw_reoqoo.resource.R
import com.gwell.loglibs.GwellLogUtils
import com.reoqoo.component_iotapi_plugin_opt.api.IGWIotOpt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * @Description: - 用户扫码添加别人二维码分享的设备
 * @Author: XIAOLEI
 * @Date: 2023/9/12
 */
@Singleton
class ShareDeviceImpl @Inject constructor(
    private val userMsgRepository: UserMsgRepository,
    private val userMsgDataSource: RemoteUserMsgDataSource,
    private val toast: IToast,
    private val configApi: IAppConfigApi,
    private val igwIotOpt: IGWIotOpt,
) : IShareDeviceApi {

    companion object {
        private const val TAG = "ShareDeviceImpl"
    }

    /**
     * onScanShareDevice 的真实实现类
     */
    private val _onScanShareQRCode = SingleLiveEvent<Map<String, String>>()

    /**
     * 已处理的设备分享消息缓存，key 为 deviceId + inviteCode
     */
    private val processedShareMsgCache: MutableSet<String> = mutableSetOf()

    private val _onShareHandled = SingleLiveEvent<Unit>()

    override val onShareHandled: LiveData<Unit>
        get() = _onShareHandled

    override fun notifyShareHandled() {
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            _onShareHandled.call()
        } else {
            _onShareHandled.postValue(Unit)
        }
    }

    /**
     * 当扫码成功，则把参数解析成 key-value，调用此函数
     * @param params 把url解析成key-value的形式传入
     */
    override fun scanShareDevice(params: Map<String, String>) {
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            _onScanShareQRCode.value = params
        } else {
            _onScanShareQRCode.postValue(params)
        }
    }

    /**
     * 当扫描成功，并且解析的livedata
     */
    override val onScanShareDevice: LiveData<Map<String, String>> get() = _onScanShareQRCode


    /**
     * 显示分享详情的弹窗
     * @param owner 上下文 fragment 或者 activity
     * @param inviteToken 分享token
     * @param deviceId 设备ID
     * @param sharerName 设备主人名称
     * @param needCheckProcessed 是否校验已处理
     * @param onClickAccept 当点击同意
     */
    override fun showShareDetailDialog(
        owner: LifecycleOwner,
        inviteToken: String,
        deviceId: String,
        sharerName: String?,
        needCheckProcessed: Boolean,
        onClickAccept: () -> Unit,
        onClickReject: (() -> Unit)?,
    ) {
        require(owner is Fragment || owner is Activity) { "required owner is fragment or activity" }
        if (needCheckProcessed && isShareProcessed(deviceId, inviteToken)) {
            GwellLogUtils.i(
                TAG,
                "share message already processed, skip dialog. deviceId=$deviceId, inviteToken=$inviteToken"
            )
            return
        }
        val scope = owner.lifecycleScope
        val context = if (owner is Fragment) {
            owner.context
        } else {
            owner as Activity
        }
        if (context == null) return

        scope.launch {
            val flow = userMsgRepository.loadDeviceShareDetail(inviteToken, deviceId)
            flow.collect { action ->
                when (action) {
                    is HttpAction.Loading -> {}
                    is HttpAction.Fail -> {
                        val t = action.t
                        if (t is ResponseNotSuccessException) {
                            val respCode = ResponseCode.getRespCode(t.code)
                            if (respCode?.code == ResponseCode.CODE_11049.code) {
                                context.showCommDialog {
                                    content = TextContent(context.getString(R.string.AA0168))
                                    actions = listOf(
                                        CommDialogAction(context.getString(R.string.AA0131))
                                    )
                                }
                            } else {
                                respCode?.msgRes?.let(toast::show)
                            }
                        }
                    }

                    is HttpAction.Success -> {
                        val detail = action.data ?: return@collect
                        showInviteDetail(
                            context,
                            scope,
                            detail,
                            inviteToken,
                            deviceId,
                            onClickAccept,
                            onClickReject
                        )
                    }
                }
            }

        }
    }

    /**
     * 显示邀请详情
     *
     * @param inviteToken 分享token
     * @param deviceId 设备ID
     */
    override suspend fun acceptShareDevice(
        inviteToken: String,
        deviceId: String
    ): RespResult<Unit> {
        markShareProcessed(deviceId, inviteToken)
        val result = Channel<RespResult<Unit>>(1)
        userMsgDataSource.acceptDeviceShareFlow(inviteToken, deviceId).collect { action ->
            when (action) {
                is HttpAction.Loading -> Unit
                is HttpAction.Fail -> {
                    val error = action.t.toShareRespResult()
                    GwellLogUtils.e(TAG, "acceptShareDevice error: $error")
                    result.trySend(error)
                }

                is HttpAction.Success -> {
                    result.trySend(RespResult.Success(Unit))
                }
            }
        }
        return result.receive()
    }

    override suspend fun rejectShareDevice(
        deviceId: String,
        inviteToken: String
    ): RespResult<Unit> {
        markShareProcessed(deviceId, inviteToken)
        val result = Channel<RespResult<Unit>>(1)
        userMsgDataSource.rejectDeviceShare(deviceId, inviteToken).collect { action ->
            when (action) {
                is HttpAction.Loading -> Unit
                is HttpAction.Fail -> {
                    val error = action.t.toShareRespResult()
                    GwellLogUtils.e(TAG, "rejectShareDevice error: $error")
                    result.trySend(error)
                }

                is HttpAction.Success -> {
                    result.trySend(RespResult.Success(Unit))
                }
            }
        }
        return result.receive()
    }

    /**
     * 将请求异常转换为带 code、msg 的结果，保证调用方能拿到服务端原始错误信息
     */
    private fun Throwable.toShareRespResult(): RespResult<Unit> {
        return if (this is ResponseNotSuccessException) {
            RespResult.ServerError(this.code, this.msg)
        } else {
            RespResult.LocalError(this)
        }
    }

    private fun showInviteDetail(
        context: Context,
        scope: CoroutineScope,
        detail: DeviceShareDetail,
        inviteToken: String,
        deviceId: String,
        onClickAccept: () -> Unit,
        onClickReject: (() -> Unit)? = null,
    ) {
        val layoutInflater = LayoutInflater.from(context)
        val now = Calendar.getInstance().timeInMillis
        if ((detail.longExpireTime * 1000) < now) {
//            toast.show(R.string.AA0168)
            context.showCommDialog {
                content = TextContent(context.getString(R.string.AA0168))
                actions = listOf(
                    CommDialogAction(context.getString(R.string.AA0131))
                )
            }
            return
        }

        context.showCommDialog {
            content = CustomContent(
                binding = FamilyDialogDevShareDetailBinding.inflate(layoutInflater),
                initView = { binding ->
                    val devName = detail.remarkName ?: configApi.getProductName(
                        "${detail.pid}",
                        detail.productModel ?: ""
                    )
                    binding.tvShareContent.text = context.getString(
                        R.string.AA0164,
                        detail.nickName
                    )
                    binding.tvDevName.text = devName
                    val imgUrl =
                        configApi.getProductImgUrl_D(
                            "${detail.pid}",
                            detail.productModel,
                            ProductImgType.INTRODUCTION
                        )
                    GwellLogUtils.i(TAG, "imgUrl $imgUrl")
                    binding.ivDevImg.loadUrl(
                        imgUrl
                    )
                    GwellLogUtils.i(
                        TAG,
                        "devShareDetail,pid:${detail.pid},devName:$devName,productImg:$imgUrl detail=$detail"
                    )
                }
            )
            actions = listOf(
                CommDialogAction(context.getString(R.string.AA0067), onClick = {
                    markShareProcessed(deviceId, inviteToken)
                    val flow = userMsgDataSource.rejectDeviceShare(deviceId, inviteToken)
                    scope.launch {
                        flow.collect { action ->
                            when (action) {
                                is HttpAction.Success -> onClickReject?.invoke()
                                is HttpAction.Fail -> {
                                    val t = action.t
                                    if (t is ResponseNotSuccessException) {
                                        val respCode = ResponseCode.getRespCode(t.code)
                                        respCode?.msgRes?.let(toast::show)
                                    }
                                }
                                is HttpAction.Loading -> Unit
                            }
                        }
                    }
                }),
                CommDialogAction(context.getString(R.string.AA0165), onClick = {
                    markShareProcessed(deviceId, inviteToken)
                    scope.launch {
                        val loadingDialog = LoadingDialog(context).also {
                            it.visibleLoadTxt(false)
                            it.show()
                        }
                        val result = try {
                            val devName = detail.remarkName ?: configApi.getProductName(
                                "${detail.pid}",
                                detail.productModel ?: ""
                            )
                            GwellLogUtils.i(
                                TAG,
                                "configApi.getProductId(${detail.pid})-> devName $devName"
                            )
                            userMsgRepository.acceptDeviceShare(
                                inviteToken,
                                devName ?: deviceId
                            )
                        } finally {
                            loadingDialog.dismiss()
                        }
                        if (result == true) {
                            onClickAccept.invoke()
                            igwIotOpt.refreshDevices()
                            context.showCommDialog {
                                content = TextContent(
                                    context.getString(R.string.AA0089)
                                )
                                actions = listOf(
                                    CommDialogAction(context.getString(R.string.AA0059)),
                                    CommDialogAction(
                                        context.getString(R.string.AA0166),
                                        onClick = {
                                            scope.launch {
                                                val isBound = igwIotOpt.isDeviceBound(deviceId)
                                                GwellLogUtils.i(TAG, "isBound $isBound")
                                                if (isBound) {
                                                    val solution = configApi.getProductSolution(
                                                        detail.pid.toString(),
                                                        detail.productModel
                                                    )
                                                    igwIotOpt.openHome(deviceId, solution)
                                                } else {
                                                    context.showCommDialog {
                                                        content =
                                                            TextContent(context.getString(R.string.AA0168))
                                                        actions = listOf(
                                                            CommDialogAction(context.getString(R.string.AA0131))
                                                        )
                                                    }
                                                }
                                            }
                                        }),
                                )
                            }
                        }
                    }
                }),
            )
        }
    }

    /**
     * 生成设备分享的唯一值
     * @param deviceId 设备ID
     * @param inviteCode 邀请码
     */
    private fun shareMsgKey(deviceId: String, inviteCode: String): String =
        "$deviceId#$inviteCode"

    /**
     * 添加处理过的分享
     * @param deviceId 设备ID
     * @param inviteCode 邀请码
     */
    private fun markShareProcessed(deviceId: String, inviteCode: String) {
        processedShareMsgCache.add(shareMsgKey(deviceId, inviteCode))
    }

    /**
     * 是否已处理
     * @param deviceId 设备ID
     * @param inviteCode 邀请码
     */
    private fun isShareProcessed(deviceId: String, inviteCode: String): Boolean =
        processedShareMsgCache.contains(shareMsgKey(deviceId, inviteCode))

}
