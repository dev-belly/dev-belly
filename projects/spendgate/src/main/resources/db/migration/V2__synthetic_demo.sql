INSERT INTO department_budget (department, period_start, limit_cents, spent_cents) VALUES
    ('Engineering', '2026-12-01', 3000000, 640000),
    ('Operations', '2026-12-01', 1800000, 0);

INSERT INTO spend_request (id, submission_key, requester, department, title, note, cents, status, submitted_at) VALUES
    ('d20d5e10-0000-4000-8000-000000000001', 'd20d5e10-0000-4000-8000-100000000001', 'lin', 'Engineering', '数据库开发环境续费', '测试环境三个月用量，供财务数据同步项目联调。', 640000, 'APPROVED', '2026-12-01T01:20:00Z'),
    ('d20d5e10-0000-4000-8000-000000000002', 'd20d5e10-0000-4000-8000-100000000002', 'lin', 'Engineering', '接口联调测试设备', '补充一台团队共用设备，覆盖低带宽和移动端验收。', 420000, 'PENDING', '2026-12-02T03:30:00Z'),
    ('d20d5e10-0000-4000-8000-000000000003', 'd20d5e10-0000-4000-8000-100000000003', 'lin', 'Engineering', '设计工具团队席位', '为前端与产品协作增加两个季度席位。', 120000, 'PENDING', '2026-12-02T06:15:00Z'),
    ('d20d5e10-0000-4000-8000-000000000004', 'd20d5e10-0000-4000-8000-100000000004', 'lin', 'Engineering', '第二套图表组件授权', '试用替代组件，跟进现有表格的导出需求。', 260000, 'REJECTED', '2026-12-01T05:00:00Z'),
    ('d20d5e10-0000-4000-8000-000000000005', 'd20d5e10-0000-4000-8000-100000000005', 'rui', 'Operations', '运营例会物料', '下季度工作坊的材料和场地布置。', 90000, 'PENDING', '2026-12-02T08:00:00Z');

INSERT INTO request_event (request_id, actor, kind, note, at)
SELECT id, requester, 'SUBMITTED', '', submitted_at FROM spend_request;

INSERT INTO request_event (request_id, actor, kind, note, at) VALUES
    ('d20d5e10-0000-4000-8000-000000000001', 'mei', 'APPROVED', '用量和报价已核对。', '2026-12-01T02:30:00Z'),
    ('d20d5e10-0000-4000-8000-000000000004', 'mei', 'REJECTED', '现有授权覆盖导出需求。', '2026-12-01T07:00:00Z');
