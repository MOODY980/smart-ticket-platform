# =============================================================
# 工单分类标签 (与 Java 端 Ticket.category 字段保持一致)
# =============================================================

CATEGORIES = [
    "NETWORK",      # 网络/VPN/连接问题
    "HARDWARE",     # 硬件/外设/打印机
    "SOFTWARE",     # 软件/Office/Teams/系统
    "ACCOUNT",      # 账号/密码/权限
    "OTHER"         # 其他/无法归类
]

LABEL_TO_INDEX = {c: i for i, c in enumerate(CATEGORIES)}
INDEX_TO_LABEL = {i: c for i, c in enumerate(CATEGORIES)}

# 低于该置信度视为低置信度, Java 端应转人工分类
LOW_CONFIDENCE_THRESHOLD = 0.60