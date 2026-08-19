"""
生成演示训练数据 (200 条, 中文工单场景)
实际项目应替换为真实人工标注数据
"""
from pathlib import Path

DATA = [
    # NETWORK (网络/VPN)
    ("VPN 连接不上, 一直超时", "NETWORK"),
    ("无法访问公司内网", "NETWORK"),
    ("内网邮箱无法登录", "NETWORK"),
    ("公司 Wifi 频繁掉线", "NETWORK"),
    ("VPN 客户端报认证错误", "NETWORK"),
    ("远程桌面连接失败", "NETWORK"),
    ("访问共享盘超时", "NETWORK"),
    ("Cisco AnyConnect 启动报错", "NETWORK"),
    ("网络打印机无法找到", "NETWORK"),
    ("内网 OA 系统打不开", "NETWORK"),
    ("VPN 密码正确但登不上", "NETWORK"),
    ("网络时断时续很卡", "NETWORK"),
    ("VPN 连接后无法访问外网", "NETWORK"),
    ("企业微信消息发不出去", "NETWORK"),
    ("视频会议频繁卡顿", "NETWORK"),
    ("VPN 突然断开连接", "NETWORK"),
    ("无法 ping 通服务器", "NETWORK"),
    ("网络代理配置异常", "NETWORK"),
    ("公司邮箱发送失败", "NETWORK"),
    ("局域网打印机离线", "NETWORK"),

    # HARDWARE (硬件)
    ("笔记本无法开机", "HARDWARE"),
    ("键盘按键失灵", "HARDWARE"),
    ("电脑蓝屏死机", "HARDWARE"),
    ("显示器闪烁", "HARDWARE"),
    ("硬盘读取异响", "HARDWARE"),
    ("打印机卡纸", "HARDWARE"),
    ("鼠标左键失灵", "HARDWARE"),
    ("笔记本风扇狂转", "HARDWARE"),
    ("外接显示器无信号", "HARDWARE"),
    ("电脑无法识别 U 盘", "HARDWARE"),
    ("笔记本电池无法充电", "HARDWARE"),
    ("耳机没有声音输出", "HARDWARE"),
    ("摄像头无法识别", "HARDWARE"),
    ("显示器花屏", "HARDWARE"),
    ("SSD 检测不到", "HARDWARE"),
    ("笔记本电脑屏幕破裂", "HARDWARE"),
    ("键盘进水", "HARDWARE"),
    ("扫描仪无法连接电脑", "HARDWARE"),
    ("电脑频繁自动重启", "HARDWARE"),
    ("打印机墨盒报错", "HARDWARE"),

    # SOFTWARE (软件)
    ("Outlook 频繁崩溃", "SOFTWARE"),
    ("Excel 表格打不开", "SOFTWARE"),
    ("Teams 无法登录", "SOFTWARE"),
    ("Office 软件无法激活", "SOFTWARE"),
    ("浏览器打开网页白屏", "SOFTWARE"),
    ("企业微信无法启动", "SOFTWARE"),
    ("PDF 文件无法打开", "SOFTWARE"),
    ("Windows 更新失败", "SOFTWARE"),
    ("杀毒软件误删文件", "SOFTWARE"),
    ("PPT 文件损坏打不开", "SOFTWARE"),
    ("VSCode 无法启动", "SOFTWARE"),
    ("浏览器插件无法加载", "SOFTWARE"),
    ("邮件客户端报错 0x800CCC0E", "SOFTWARE"),
    ("Windows 资源管理器卡死", "SOFTWARE"),
    ("无法安装公司 VPN 软件", "SOFTWARE"),
    ("金山文档同步失败", "SOFTWARE"),
    ("企业邮箱客户端配置错误", "SOFTWARE"),
    ("CAD 软件启动崩溃", "SOFTWARE"),
    ("钉钉无法发送消息", "SOFTWARE"),
    ("Windows Defender 关闭不了", "SOFTWARE"),

    # ACCOUNT (账号/密码/权限)
    ("忘记域账号密码", "ACCOUNT"),
    ("账号被锁定", "ACCOUNT"),
    ("申请 OA 系统权限", "ACCOUNT"),
    ("无法修改密码", "ACCOUNT"),
    ("邮箱密码重置", "ACCOUNT"),
    ("申请 GitLab 仓库权限", "ACCOUNT"),
    ("新员工账号开通", "ACCOUNT"),
    ("员工离职账号禁用", "ACCOUNT"),
    ("申请 VPN 远程访问权限", "ACCOUNT"),
    ("申请 Jenkins 部署权限", "ACCOUNT"),
    ("两因素认证丢失", "ACCOUNT"),
    ("员工转岗权限调整", "ACCOUNT"),
    ("账号密码过期提醒", "ACCOUNT"),
    ("申请数据库只读权限", "ACCOUNT"),
    ("无法登录公司门户", "ACCOUNT"),
    ("申请堡垒机访问权限", "ACCOUNT"),
    ("权限过大需要回收", "ACCOUNT"),
    ("申请 Log 查看权限", "ACCOUNT"),
    ("员工外部协作账号", "ACCOUNT"),
    ("域账号异常登录", "ACCOUNT"),

    # OTHER (其他)
    ("会议室投影仪预约", "OTHER"),
    ("办公用品申请", "OTHER"),
    ("公司班车咨询", "OTHER"),
    ("工位调整申请", "OTHER"),
    ("门禁卡补办", "OTHER"),
    ("名片印制申请", "OTHER"),
    ("员工体检预约", "OTHER"),
    ("培训报名咨询", "OTHER"),
    ("差旅报销问题", "OTHER"),
    ("会议室空调维修", "OTHER"),
    ("咖啡机故障", "OTHER"),
    ("办公室绿植浇水", "OTHER"),
    ("加班餐申请", "OTHER"),
    ("公司年会报名", "OTHER"),
    ("员工手册咨询", "OTHER"),
    ("入职流程咨询", "OTHER"),
    ("离职手续办理", "OTHER"),
    ("公章使用申请", "OTHER"),
    ("公司制度咨询", "OTHER"),
    ("公告信息推送", "OTHER"),
]


def main() -> None:
    import csv
    out = Path("data/train.csv")
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["text", "label"])
        for text, label in DATA:
            w.writerow([text, label])
    print(f"已生成 {len(DATA)} 条训练样本 -> {out}")


if __name__ == "__main__":
    main()