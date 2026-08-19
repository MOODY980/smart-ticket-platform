-- =============================================================
-- 演示数据: 默认账号 admin/123456, agent/123456, user/123456
-- BCrypt cost 10: 123456 -> $2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy
-- =============================================================

USE smart_ticket;

-- 清空旧演示数据
DELETE FROM sys_user;

INSERT INTO sys_user (username, password, real_name, email, role, status, expertise) VALUES
('admin', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '系统管理员', 'admin@platform.com', 'ADMIN', 1, NULL),
('agent', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '处理人员-网络', 'agent@platform.com', 'AGENT', 1, 'network,hardware'),
('agent2', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '处理人员-软件', 'agent2@platform.com', 'AGENT', 1, 'software,account'),
('user', '$2b$10$WRJJIwTs1Z./J8GWKHmarOryAZ8aIDl8/Fuu9kc4NhMg8XNf6iCSm',
 '普通用户', 'user@platform.com', 'USER', 1, NULL);

-- =============================================================
-- Phase 3: RAG 知识库演示文档 (5 篇)
-- =============================================================
DELETE FROM kb_document;

INSERT INTO kb_document (id, title, category, access_level, current_version, status) VALUES
(1, 'VPN 连接故障排查手册',         'NETWORK',  'PUBLIC',    1, 1),
(2, '打印机卡纸自助恢复指南',         'HARDWARE', 'PUBLIC',    1, 1),
(3, '账号密码重置流程',             'ACCOUNT',  'INTERNAL',  1, 1),
(4, '企业微信客户端常见问题',         'SOFTWARE', 'PUBLIC',    1, 1),
(5, '内网代理与远程办公规范 (管理员)', 'NETWORK',  'ADMIN',     1, 1);

DELETE FROM kb_chunk;

-- 文档 1: VPN (NETWORK, PUBLIC)
INSERT INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(1, 1, 1, 'VPN 客户端登录失败时, 首先检查网络连接: 打开浏览器访问公司官网, 确认本地网络可达。'),
(1, 1, 2, 'VPN 认证错误通常由证书过期或密码错误导致。重置 AD 域密码后, 需在 VPN 客户端的设置中重新输入密码, 而非使用记住的旧密码。'),
(1, 1, 3, '若长时间不使用 VPN 客户端会自动断开。建议在出差前手动测试一次 VPN 连通性, 避免临行前才发现问题。');

-- 文档 2: 打印机 (HARDWARE, PUBLIC)
INSERT INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(2, 1, 1, '打印机卡纸时, 请先关闭电源, 打开前盖板, 顺着出纸方向缓慢抽出卡住的纸张, 切勿反向硬拉以免撕碎纸张。'),
(2, 1, 2, '如果打印机反复卡纸, 请检查纸张规格是否符合要求: A4 70-80g 普通纸, 避免使用受潮或卷曲的纸张。'),
(2, 1, 3, '墨盒/碳粉指示灯闪烁表示耗材即将耗尽, 请联系行政部领取新耗材, 自行更换前请参考打印机盖板内侧的型号说明。');

-- 文档 3: 账号 (ACCOUNT, INTERNAL)
INSERT INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(3, 1, 1, '忘记密码的员工可通过企业微信扫码进入自助重置流程, 系统会向预留手机号发送验证码。'),
(3, 1, 2, '如手机号已变更或失效, 请本人携带工牌到 IT 服务台 (A 座 12 楼) 进行人工核验重置, 不可代办。'),
(3, 1, 3, '新员工入职账号默认密码为工号后六位, 首次登录后必须修改密码且长度不小于 8 位、包含大小写字母与数字。');

-- 文档 4: 企业微信 (SOFTWARE, PUBLIC)
INSERT INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(4, 1, 1, '企业微信无法启动多数是缓存损坏导致, 关闭客户端后删除 %AppData%\\Tencent\\WXWork 目录再重启即可。'),
(4, 1, 2, '消息发送失败时先检查网络代理设置: 设置 -> 网络 -> 代理, 取消勾选不必要的代理, 关闭后重试。');

-- 文档 5: 内网代理 (NETWORK, ADMIN)
INSERT INTO kb_chunk (document_id, version, chunk_no, content) VALUES
(5, 1, 1, '管理员在为用户配置远程办公时, 必须在堡垒机系统内分配独立账号并设置 MFA, 禁止共享账号。'),
(5, 1, 2, '内网代理服务器每季度轮换一次访问凭证, 凭证通过加密邮件发送给部门接口人, 24 小时内必须更新到本地。');