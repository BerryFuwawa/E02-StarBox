package com.e02.starbox.preview;
/** Human-facing labels; transport enums stay in the developer API, not in normal screens. */
public final class NavigationMessages {
    public static String code(String code){
        if(code==null)return "请求未完成，请检查投送状态";
        switch(code){case "OK":return "接口可用";case "APPROVED":return "已允许接入";case "PENDING_USER_APPROVAL":return "请在星匣的应用接入页面允许本应用";case "OPEN_PREVIEW_FIRST":return "请先打开星匣的应用接入页面";
            case "IDLE":return "尚未建立导航连接";case "DISCONNECTED":return "导航接口已断开，请重新连接";
            case "PREVIEW_ONLY":return "预览数据已接收";case "READY":return "已准备，等待发送导航";case "QUEUED":return "已接收，正在核对显示";case "DISPLAY_CONFIRMED":return "导航字段已确认，请观察仪表与HUD";
            case "ENDING":return "正在停止并恢复";case "RESTORED":return "原值已恢复，请确认两块屏内容清除";case "ENDED":return "导航连接已结束";case "NO_SESSION":return "连接已结束，请重新开始";
            case "PHYSICAL_DISABLED":return "请先在星匣中启用第三方实体投送";case "NOT_APPROVED":return "尚未允许本应用接入";case "NOT_ENABLED":case "SERVICE_STOPPED":return "请先打开星匣";
            case "BUSY":return "已有导航连接或恢复任务正在进行";case "RECOVERY_REQUIRED":case "RECOVERY_UNCONFIRMED":return "恢复尚未确认，请在星匣中处理后再开始";
            case "STALE_SEQUENCE":return "请发送新的导航数据";case "INVALID_DATA":case "INVALID_ROAD":case "INVALID_DISTANCE":case "INVALID_TURN":case "INVALID_LANES":return "导航内容格式不正确";
            case "PHYSICAL_LANES_UNAVAILABLE":case "LANE_SESSION_REQUIRED":return "请先停止当前连接，再选择车道投送";case "LANES_NOT_APPROVED":return "请在星匣中单独允许本应用投送车道";case "OUTPUT_MODE_MISMATCH":return "请结束当前连接，再选择投送方式";
            case "TURN_REQUIRES_NEW_DISTANCE":return "更换转向时请同时填写新的实际距离";
            case "ROOT_OUTPUT_UNAVAILABLE":return "当前授权暂不支持导航投送，请先结束提权，再启用独立授权";
            case "ROOT_OUTPUT_UPDATE_REQUIRED":return "导航服务待更新，请前往「后台活跃 → 系统辅助保活」启用并修复，再重新开始";
            case "FAILED":return "显示未能开始，请检查驻车、Root和原厂导航状态";case "CANCELLED":return "本次显示已取消";default:return "请求未完成，请检查投送状态";
        }
    }
    public static String code(String code,String restoration){return "RESTORED".equals(code)&&"EMPTY_LANES_CLEARED".equals(restoration)?"原车道为空，测试车道已清除，请确认两块屏":code(code);}
    public static String describe(NavigationApiSession.State state){return code(state.code,state.restoration);}
}
