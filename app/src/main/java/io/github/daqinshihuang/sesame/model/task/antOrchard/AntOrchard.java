package io.github.daqinshihuang.sesame.model.task.antOrchard;

import io.github.daqinshihuang.sesame.data.ConfigV2;
import io.github.daqinshihuang.sesame.entity.AlipayAntOrchardTaskList;
import io.github.daqinshihuang.sesame.entity.AlipayOrchardChouChouLeTaskList;
import io.github.daqinshihuang.sesame.entity.AlipayPlantScene;
import io.github.daqinshihuang.sesame.entity.AlipayUser;
import io.github.daqinshihuang.sesame.data.ModelFields;
import io.github.daqinshihuang.sesame.data.ModelGroup;
import io.github.daqinshihuang.sesame.data.task.ModelTask;
import io.github.daqinshihuang.sesame.data.task.TaskAttemptPolicy;
import io.github.daqinshihuang.sesame.data.task.TaskAttemptPolicy.Outcome;
import io.github.daqinshihuang.sesame.data.task.TaskAward;
import io.github.daqinshihuang.sesame.hook.Toast;
import io.github.daqinshihuang.sesame.model.base.TaskCommon;
import io.github.daqinshihuang.sesame.model.base.TaskAlternative;
import io.github.daqinshihuang.sesame.model.base.TaskRateLimiter;
import io.github.daqinshihuang.sesame.data.modelFieldExt.BooleanModelField;
import io.github.daqinshihuang.sesame.data.modelFieldExt.ChoiceModelField;
import io.github.daqinshihuang.sesame.data.modelFieldExt.IntegerModelField;
import io.github.daqinshihuang.sesame.data.modelFieldExt.SelectModelField;
import io.github.daqinshihuang.sesame.model.task.antGame.GameTask;
import io.github.daqinshihuang.sesame.model.task.antGame.MiniGameTaskTable;
import io.github.daqinshihuang.sesame.model.task.antGame.MiniGameVendorReporter;
import io.github.daqinshihuang.sesame.util.Log;
import io.github.daqinshihuang.sesame.util.MessageUtil;
import io.github.daqinshihuang.sesame.util.Status;
import io.github.daqinshihuang.sesame.util.TimeUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

import io.github.daqinshihuang.sesame.util.*;
import io.github.daqinshihuang.sesame.util.idMap.AntOrchardTaskListMap;
import io.github.daqinshihuang.sesame.util.idMap.OrchardChouChouLeTaskListMap;
import io.github.daqinshihuang.sesame.util.idMap.PlantSceneIdMap;
import io.github.daqinshihuang.sesame.util.idMap.UserIdMap;

import java.util.*;


public class AntOrchard extends ModelTask {
    private static final String TAG = "AntOrchard";
    private static final String NAME = "农场";
    private static final ModelGroup GROUP = ModelGroup.ORCHARD;
    private String[] wuaList;
    private String userId;

    // 模型字段定义
    private IntegerModelField executeInterval;
    private BooleanModelField orchardListTask;
    private BooleanModelField AutoAntOrchardTaskList;
    private SelectModelField AntOrchardTaskList;
    private BooleanModelField orchardSpreadManure;
    private BooleanModelField useBatchSpread;
    private SelectModelField orchardSpreadManureSceneList;
    private IntegerModelField orchardSpreadManureCount;
    private BooleanModelField orchardAutoChangeSeed;
    private BooleanModelField orchardRabbitGain;
    private BooleanModelField orchardTeamIntimacy;
    private BooleanModelField orchardFarmLink;
    private BooleanModelField orchardLimitedTimeChallenge;
    private BooleanModelField orchardSubplotsTask;
    private BooleanModelField orchardAdRightsTask;

    private BooleanModelField drawGameCenterAward;
    private BooleanModelField receiveOrchardGameStay;
    private ChoiceModelField driveAnimalType;
    private SelectModelField driveAnimalList;
    private BooleanModelField batchHireAnimal;
    private SelectModelField doNotHireList;
    private SelectModelField doNotWeedingList;
    private BooleanModelField assistFriend;
    private SelectModelField assistFriendList;
    private BooleanModelField orchardChouChouLe;
    private BooleanModelField AutoOrchardChouChouLeTaskList;
    private BooleanModelField orchardAutoHarvest;
    private BooleanModelField orchardAutoPlant;
    private SelectModelField OrchardChouChouLeTaskList;
    private BooleanModelField supportAgriDraw;
    private static int fertilizerProgress = 0;

    /**
     * 助农活动期标识：换活动只改这里（当前昭通苹果）。
     * <p>查询活动与领取阶段奖励都用它，两个接口的 periodId 必须与活动一致，否则领不到奖。
     */
    private static final String SUPPORT_AGRI_PERIOD_ID = "ZHAOTONG_APPLE";

    /** 当前施肥进度基准（供 219 道具突破模块读取/回写） */
    public static int getFertilizerProgress() {
        return fertilizerProgress;
    }

    public static void setFertilizerProgress(int value) {
        fertilizerProgress = Math.max(0, value);
    }

    /** 本次施肥是否用一键5次批量（由 canSpreadManure 判定，doSpreadManure 消费） */
    private static boolean spreadUseBatchThisTime = false;

    /** 本次施肥前服务端已计的施肥次数（canSpreadManure 写入，日志显示当前次数用） */
    private static int spreadUsedTimes = 0;

    /** 本轮是否已记过「已达次数上限」：主场景额度用完后每轮还会再查一次，只留一行 */
    private static boolean spreadLimitLoggedThisRun = false;

    /** 主账号肥料余额与单次消耗（本轮缓存）：两个场景同池，yeb 复用即可，不再多查一次 */
    private static int spreadHappyPoint = -1;
    private static int spreadWateringCost = -1;

    /** 本轮是否已记过「肥料不足」：同池的另一个场景不再重复播报同一事实 */
    private static boolean spreadShortageLoggedThisRun = false;

    /**
     * 施肥计数所属日期（yyyy/MM/dd）。
     * <p>施肥次数是「当日」概念，进程跨 0 点常驻时 static 字段不会自动清零，
     * 会把昨天的次数当成今天的继续累加，故按日期戳判断是否跨天并重置。
     */
    private static String spreadStatDate = "";

    private static final ArrayList<String> enableSceneList = new ArrayList<>();

    /* ============ 换种 / 队员让路 / 219 道具突破状态 ============ */

    private static final int ROLE_UNKNOWN = 0;
    private static final int ROLE_CAPTAIN = 1;
    private static final int ROLE_MEMBER = 2;
    private static int teamRole = ROLE_UNKNOWN;

    private static String curSeedCode = "";
    private static String curSeedName = "";
    private static String curSeedValue = "";
    private static int curSeedLevel = -1;
    private static int curSeedMaxLevel = -1;
    private static double curSeedPercent = 0.0d;
    private static double curSeedPrice = -1;
    private static int curSeedTotalValue = 0;
    private static volatile Boolean curCanChangeSeed = null;
    private static boolean orchardCanExchange = false;

    private static double rabbitAmount = -1;
    private static int rabbitMaxAmount = -1;

    private static final int BREAKTHROUGH_219_TARGET = 219;
    private static final int BREAKTHROUGH_204_TARGET = 204;
    private static final int ITEM_WATERING_TIMES = 20;
    private static final String FLAG_BREAKTHROUGH_219_DONE = "orchardBreakthrough219";
    private static final String FLAG_219_FAILED_TODAY = "orchardBreakthrough219Failed";
    private static boolean breakthrough219TriedThisRun = false;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public ModelGroup getGroup() {
        return GROUP;
    }

    @Override
    public ModelFields getFields() {
        ModelFields modelFields = new ModelFields();
        modelFields.addField(executeInterval = new IntegerModelField("executeInterval", "执行间隔(毫秒)", 500, 500, null));
        modelFields.addField(orchardListTask = new BooleanModelField("orchardListTask", "农场任务", false));
        modelFields.addField(AutoAntOrchardTaskList = new BooleanModelField("AutoAntOrchardTaskList", "农场任务 | 自动黑名单", true).setDependsOn("orchardListTask"));
        modelFields.addField(AntOrchardTaskList = new SelectModelField("AntOrchardTaskList", "农场任务 | 黑名单列表", new LinkedHashSet<>(), AlipayAntOrchardTaskList::getList).setDependsOn("AutoAntOrchardTaskList"));
        modelFields.addField(orchardSpreadManure = new BooleanModelField("orchardSpreadManure", "农场施肥 | 开启", false));
        modelFields.addField(useBatchSpread = new BooleanModelField("useBatchSpread", "一键施肥5次(边界突破)", false)
                .setDependsOn("orchardSpreadManure")
                .setDescription("开启后全程一键5次：先单次补足到5的整数倍，之后批量推进，总次数精确等于每日次数；每日次数填204或219时自动启用批量来完成突破（肥料不足5倍时退回单次）"));
        modelFields.addField(orchardSpreadManureSceneList = new SelectModelField("orchardSpreadManureSceneList", "农场施肥 | 场景列表", new LinkedHashSet<>(), AlipayPlantScene::getList)
                .setDependsOn("orchardSpreadManure")
                .setDescription("只对勾选且服务端已下发的场景施肥"));
        modelFields.addField(orchardSpreadManureCount = new IntegerModelField("orchardSpreadManureCount", "农场施肥 | 每日次数", 3, 1, 219)
                .setDependsOn("orchardSpreadManure")
                .setDescription("填1-200：填多少就施肥多少次；填204：走到199次后用一键5次突破到204；填219：走到199次后用「快速施肥20次」道具突破到219（道具没成自动降级204）"));
        modelFields.addField(orchardAutoChangeSeed = new BooleanModelField("orchardAutoChangeSeed", "自动换种（30换种20）", false)
                .setDependsOn("orchardSpreadManure")
                .setDescription("仅队长生效：当前是20-30元档作物、等级≥12且当前等级进度≥30%时自动换成10-20元档价值最高的种子；队员在同一条件下会停止施肥让路，等队长换种"));
        modelFields.addField(orchardRabbitGain = new BooleanModelField("orchardRabbitGain", "兔子肥料 | 满50g 收取", true)
                .setDescription("兔子每秒产0.5g、满50g封顶；6点后才收，每天最多收8次"));
        modelFields.addField(orchardTeamIntimacy = new BooleanModelField("orchardTeamIntimacy", "小队亲密度 | 领取肥料礼包", true)
                .setDescription("队伍亲密度到50/100/150各领一档，合计2000g肥料；6点后才领"));
        modelFields.addField(orchardFarmLink = new BooleanModelField("orchardFarmLink", "庄园互通美食 | 开启", false)
                .setDescription("庄园气泡下发的「施肥一次领美食」联动任务：用专属入口查任务，施肥一次完成后领取美食道具（与普通施肥共用当日次数）"));
        modelFields.addField(orchardLimitedTimeChallenge = new BooleanModelField("orchardLimitedTimeChallenge", "限时挑战 | 开启", false)
                .setDescription("环形轮次任务：自动补足子任务（施肥/游戏/广告）后领取轮次奖励，建议放在主施肥之后执行"));
        modelFields.addField(orchardSubplotsTask = new BooleanModelField("orchardSubplotsTask", "许愿/营地支线 | 开启", false)
                .setDescription("查询并处理许愿活动与居民营地接管支线（账号未开放时当天自动跳过）"));
        modelFields.addField(orchardAdRightsTask = new BooleanModelField("orchardAdRightsTask", "农场广告权益任务", true)
                .setDescription("自动领取芭芭农场三类肥料：扩展推荐位广告（约5次×1000g）、施肥礼包广告（最多50次×1000g，达到602上限自动停）、任务列表里奖励为肥料的已完成任务；每日上限服务端会标记并在当天跳过"));
        modelFields.addField(drawGameCenterAward = new BooleanModelField("drawGameCenterAward", "农场乐园 | 游戏宝箱", true));
        modelFields.addField(receiveOrchardGameStay = new BooleanModelField("receiveOrchardGameStay", "游戏时长任务 | 开启", false));
        //modelFields.addField(driveAnimalType = new ChoiceModelField("driveAnimalType", "驱赶小鸡 | 动作", DriveAnimalType.NONE, DriveAnimalType.nickNames));
        //modelFields.addField(driveAnimalList = new SelectModelField("driveAnimalList", "驱赶小鸡 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList));
        //modelFields.addField(batchHireAnimal = new BooleanModelField("batchHireAnimal", "捉鸡除草 | 开启", false));
        //modelFields.addField(doNotHireList = new SelectModelField("doNotHireList", "捉鸡除草 | 不捉鸡列表", new LinkedHashSet<>(), AlipayUser::getList));
        //modelFields.addField(doNotWeedingList = new SelectModelField("doNotWeedingList", "捉鸡除草 | 不除草列表", new LinkedHashSet<>(), AlipayUser::getList));
        modelFields.addField(assistFriend = new BooleanModelField("assistFriend", "分享助力 | 开启", false));
        modelFields.addField(assistFriendList = new SelectModelField("assistFriendList", "分享助力 | 好友列表", new LinkedHashSet<>(), AlipayUser::getList).setDependsOn("assistFriend"));
        modelFields.addField(orchardChouChouLe = new BooleanModelField("orchardChouChouLe", "抽抽乐(阿肥寻宝记)", false));
        modelFields.addField(AutoOrchardChouChouLeTaskList = new BooleanModelField("AutoOrchardChouChouLeTaskList", "抽抽乐任务 | 自动黑名单", true).setDependsOn("orchardChouChouLe"));
        modelFields.addField(OrchardChouChouLeTaskList = new SelectModelField("OrchardChouChouLeTaskList", "抽抽乐任务 | 黑名单列表", new LinkedHashSet<>(), AlipayOrchardChouChouLeTaskList::getList).setDependsOn("AutoOrchardChouChouLeTaskList"));
        modelFields.addField(supportAgriDraw = new BooleanModelField("supportAgriDraw", "助农刮刮乐(好农货抽抽乐)", false)
                .setDescription("自动领取助农成就奖励（各阶段肥料）并刮刮乐，与「抽抽乐(阿肥寻宝记)」是两个不同活动"));
        modelFields.addField(orchardAutoHarvest = new BooleanModelField("orchardAutoHarvest", "自动收果树 | 开启", false));
        modelFields.addField(orchardAutoPlant = new BooleanModelField("orchardAutoPlant", "自动种果树 | 开启", false).setDependsOn("orchardAutoHarvest"));
        return modelFields;
    }

    @Override
    public Boolean check() {
        // 假设TaskCommon.IS_ENERGY_TIME存在
        // 如果没有这个字段，可以注释掉或创建
        if (TaskCommon.IS_ENERGY_TIME) {
            Log.i("任务暂停⏸️芭芭农场:当前为只收能量时间");
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        try {
            // 服务器提示“暂时无法使用芭芭农场”或本模块连续命中风控时，本轮整体跳过
            if (io.github.daqinshihuang.sesame.model.base.TaskCommon.skipModuleIfUnavailable(TAG, "本轮芭芭农场任务")) {
                return;
            }
            userId = UserIdMap.getCurrentUid();
            resetSpreadStatIfAccountChanged(userId);
            snapshotSpreadConfig();
            if (!checkOrchardOpen()) {
                return;
            }

            // 检测点A：index 解析完立刻判换种（换种不吃施肥次数，浇完也能当场换）
            tryChangeSeed("进园");

            //初始任务列表
            if (!Status.hasFlagToday("BlackList::initAntOrchard")) {
                initAntOrchardTaskListMap(AutoAntOrchardTaskList.getValue(), orchardListTask.getValue(), orchardChouChouLe.getValue(), AutoOrchardChouChouLeTaskList.getValue());
                Status.flagToday("BlackList::initAntOrchard");
            }
            // 额外信息获取（每日肥料包 + 兔子存量快照）
            extraInfoGet();

            // 兔子自产肥料：满了收、没满零请求
            if (Boolean.TRUE.equals(orchardRabbitGain.getValue())) {
                try {
                    OrchardRabbitGain.collect(userId, rabbitAmount, rabbitMaxAmount);
                } catch (Throwable t) {
                    Log.err(TAG, "兔子肥料 err:", t);
                }
            }

            // 执行农场任务
            if (orchardListTask.getValue()) {
                // 庄园互通美食：排在主施肥之前先把自己那 1 次用掉；219 模式剩最后 1 次时本轮让路
                if (Boolean.TRUE.equals(orchardFarmLink.getValue())) {
                    try {
                        FarmOrchardLink.start(userId, reserveLastWateringFor219());
                    } catch (Throwable t) {
                        Log.err(TAG, "互通美食 err:", t);
                    }
                }
                orchardListTask();
            }

            // 小队亲密度礼包（内部 6 点门禁）
            if (Boolean.TRUE.equals(orchardTeamIntimacy.getValue())) {
                try {
                    OrchardTeamIntimacy.claim(userId);
                } catch (Throwable t) {
                    Log.err(TAG, "小队亲密度 err:", t);
                }
            }

            // 执行施肥逻辑（读 run() 开头快照的配置，避免中途别的账号加载配置把开关换掉）
            if (spreadCfgEnabled) {
                orchardSpreadManure();
            }

            // 好友助力
            if (assistFriend.getValue()) {
                orchardAssistFriend();
            }

            // 农场抽抽乐
            if (orchardChouChouLe.getValue()) {
                orchardChouChouLe();
            }

            // 助农刮刮乐（好农货抽抽乐）
            if (supportAgriDraw.getValue()) {
                orchardSupportAgriDraw();
            }

            // 农场广告类肥料：静默领取，不在记录页/日志中输出
            collectOrchardAdFertilizer();

            // 完成游戏时长任务: 极速模拟游玩悬浮球游戏领肥料
            if (receiveOrchardGameStay.getValue()) {
                AntOrchardGameStayTask.execute();
            }
            // 自动收果树/种果树
            if (Boolean.TRUE.equals(orchardAutoHarvest.getValue())) {
                AntOrchardAutoHarvest.harvest(Boolean.TRUE.equals(orchardAutoPlant.getValue()));
            }
            // 限时挑战：子任务含施肥，放在主施肥之后用剩下的次数
            if (Boolean.TRUE.equals(orchardLimitedTimeChallenge.getValue())) {
                try {
                    limitedTimeChallenge();
                } catch (Throwable t) {
                    Log.err(TAG, "限时挑战 err:", t);
                }
            }
            // 许愿 / 居民营地支线
            if (Boolean.TRUE.equals(orchardSubplotsTask.getValue())) {
                try {
                    querySubplotsActivity("WISH");
                    querySubplotsActivity("CAMP_TAKEOVER");
                } catch (Throwable t) {
                    Log.err(TAG, "许愿/营地支线 err:", t);
                }
            }
            // 首页仪表盘：芭芭农场信息（复用一次首页数据，供 HomeDashboard 解析）
            logOrchardDashboard();

        } catch (Throwable t) {
            Log.err(TAG, "start.run err:", t);
        } finally {
            // 农场模块结束：输出该账号本轮肥料汇总（庄园/新村等来源一并计入）
            FarmFertilizerStats.logAccountSummary();
        }
    }

    /**
     * 农场抽抽乐（阿肥寻宝记 / 农场抽抽乐普通版）
     * 流程：进入活动 → 遍历场景领取已完成任务奖励 → 同步次数 → 循环抽奖至次数为 0
     */
    private void orchardChouChouLe() {
        try {
            String res = AntOrchardRpcCall.enterDrawActivityantorchard("", "ANTORCHARD_DRAW_TIMES", "antorchard");
            JSONObject resData = new JSONObject(res);
            // 该接口只回 code=100000000 + desc=处理成功，没有 success 字段，checkSuccess 会误判失败
            if (!"100000000".equals(resData.optString("code")) && !MessageUtil.checkSuccess(TAG, resData)) {
                return;
            }
            // 当前响应把 drawActivity 直接放在顶层（对象，非数组）；旧结构才是 drawSceneGroups/drawScene
            JSONObject drawActivity = resData.optJSONObject("drawActivity");
            if (drawActivity != null) {
                orchardChouChouLeScene(drawActivity.optString("activityId"),
                        drawActivity.optString("name"), drawActivity.optString("sceneCode"));
                return;
            }
            JSONArray drawSceneGroups = resData.optJSONArray("drawSceneGroups");
            if (drawSceneGroups == null) {
                JSONObject drawScene = resData.optJSONObject("drawScene");
                if (drawScene != null) {
                    drawSceneGroups = new JSONArray();
                    drawSceneGroups.put(drawScene);
                }
            }
            if (drawSceneGroups == null) {
                return;
            }
            for (int i = 0; i < drawSceneGroups.length(); i++) {
                JSONObject drawScene = drawSceneGroups.optJSONObject(i);
                if (drawScene == null) {
                    continue;
                }
                JSONObject inner = drawScene.optJSONObject("drawActivity");
                if (inner == null) {
                    continue;
                }
                orchardChouChouLeScene(inner.optString("activityId"),
                        inner.optString("name"), inner.optString("sceneCode"));
            }
        } catch (Throwable t) {
            Log.err(TAG, "orchardChouChouLe err:", t);
        }
    }

    /**
     * 助农刮刮乐（好农货抽抽乐）：领助农成就奖励 + 刮刮乐。
     * <p>流程：查活动 → 逐个领取已达标的阶段奖励 → 进入活动取可刮次数 → 连刮优先、单刮清零。
     * <p>阶段奖励在服务端领完即置 {@code claimable=false}，刮奖次数领完即扣减，
     * 两个环节都由服务端状态驱动，天然幂等。
     */
    private void orchardSupportAgriDraw() {
        try {
            String res = AntOrchardRpcCall.querySupportAgriActivity(SUPPORT_AGRI_PERIOD_ID);
            JSONObject resData = new JSONObject(res);
            if (!isSupportAgriSuccess(resData)) {
                Log.i(TAG, "助农刮刮乐:查询活动失败:" + resData);
                return;
            }
            JSONObject activity = resData.optJSONObject("activity");
            if (activity == null || !"COUNTING".equals(activity.optString("status"))) {
                Log.i(TAG, "助农刮刮乐:活动未在进行中");
                return;
            }
            String activityId = activity.optString("drawActivityId");
            if (activityId.isEmpty()) {
                return;
            }
            JSONObject personal = resData.optJSONObject("personal");

            // 1. 领取已达标的助农成就奖励（按阶段领，领完服务端置 claimable=false）
            if (personal != null) {
                JSONArray stages = personal.optJSONArray("stages");
                if (stages != null) {
                    for (int i = 0; i < stages.length(); i++) {
                        JSONObject stage = stages.optJSONObject(i);
                        if (stage == null || !stage.optBoolean("claimable")) {
                            continue;
                        }
                        String stageId = stage.optString("stageId");
                        if (stageId.isEmpty()) {
                            continue;
                        }
                        JSONObject badge = stage.optJSONObject("badge");
                        JSONObject bdi = badge == null ? null : badge.optJSONObject("badgeDisplayInfo");
                        String medalName = bdi == null ? stageId : bdi.optString("medalName", stageId);
                        int rewardAmount = bdi == null ? 0 : bdi.optInt("rewardManureAmount");
                        JSONObject claimJo = new JSONObject(AntOrchardRpcCall.claimSupportAgriReward(
                                SUPPORT_AGRI_PERIOD_ID, stageId));
                        // antorchard 系列的成功标志不统一（有的回 resultCode=100，有的只有 success），
                        // 这里直接读字段判定，避免用 checkResultCode/checkSuccess 时
                        // 一个判成功、另一个又打一行错误日志
                        if (isSupportAgriSuccess(claimJo)) {
                            Log.farm("助农奖🏅领取[" + medalName + "]#" + rewardAmount + "肥");
                            FarmFertilizerStats.add(rewardAmount);
                        } else {
                            Log.i(TAG, "助农奖🏅领取[" + medalName + "]失败:" + claimJo);
                        }
                        TimeUtil.sleep(800);
                    }
                }
            }

            // 2. 刮刮乐：先进入活动拿本轮可刮次数（drawAsset.blance），不能直接刮
            JSONObject enterJo = new JSONObject(AntOrchardRpcCall.enterDrawActivityGoodsDraw(activityId));
            if (!isSupportAgriSuccess(enterJo)) {
                Log.i(TAG, "助农刮刮乐:进入活动失败:" + enterJo);
                return;
            }
            JSONObject drawAsset = enterJo.optJSONObject("drawAsset");
            int blance = drawAsset == null ? 0 : drawAsset.optInt("blance");
            if (blance <= 0) {
                Log.i(TAG, "助农刮刮乐:今日可刮次数已用完");
                return;
            }
            Log.i(TAG, "助农刮刮乐:可刮" + blance + "次");

            // 连刮优先（每次 5 张），剩余不足 5 次再单刮清零
            while (blance >= 5) {
                JSONObject batchJo = new JSONObject(AntOrchardRpcCall.batchDrawantorchard(activityId, 5));
                if (!isSupportAgriSuccess(batchJo) || !batchJo.has("drawAsset")) {
                    Log.i(TAG, "助农刮刮乐:刮奖失败:" + batchJo);
                    return;
                }
                JSONArray drawResultList = batchJo.optJSONArray("drawResultList");
                if (drawResultList != null) {
                    for (int i = 0; i < drawResultList.length(); i++) {
                        JSONObject item = drawResultList.optJSONObject(i);
                        logSupportAgriPrize(item == null ? null : item.optJSONObject("prizeVO"));
                    }
                }
                blance = batchJo.getJSONObject("drawAsset").optInt("blance");
                TimeUtil.sleep(800);
            }
            while (blance > 0) {
                JSONObject drawJo = new JSONObject(AntOrchardRpcCall.drawGoodsDraw(activityId));
                if (!isSupportAgriSuccess(drawJo) || !drawJo.has("drawAsset")) {
                    Log.i(TAG, "助农刮刮乐:刮奖失败:" + drawJo);
                    return;
                }
                logSupportAgriPrize(drawJo.optJSONObject("prizeVO"));
                blance = drawJo.getJSONObject("drawAsset").optInt("blance");
                TimeUtil.sleep(800);
            }
        } catch (Throwable t) {
            Log.err(TAG, "orchardSupportAgriDraw err:", t);
        }
    }

    /**
     * 助农接口成功判定：antorchard 系列的标志不统一，兼容三种形态。
     * <p>{@code resultCode} 为 100/SUCCESS、为 {@code success=true}、或回 {@code code=100000000}
     * 都算成功（最后一种是抽抽乐活动类接口的形态）。
     */
    private static boolean isSupportAgriSuccess(JSONObject jo) {
        if (jo == null) {
            return false;
        }
        String resultCode = jo.optString("resultCode");
        if ("100".equals(resultCode) || "SUCCESS".equalsIgnoreCase(resultCode)) {
            return true;
        }
        if (jo.optBoolean("success") || jo.optBoolean("isSuccess")) {
            return true;
        }
        return "100000000".equals(jo.optString("code"));
    }

    /**
     * 打印单张刮刮乐的奖励。
     * <p>刮奖响应里肥料走 {@code decideAwardCount}（克），其余奖品走 {@code prizeNum}（个）。
     */
    private void logSupportAgriPrize(JSONObject prizeVO) {        try {
            if (prizeVO == null) {
                return;
            }
            FarmFertilizerStats.addFromPrize(prizeVO);
            String prizeName = prizeVO.optString("prizeName");
            if (prizeName.isEmpty()) {
                return;
            }
            String decided = prizeVO.optString("decideAwardCount");
            StringBuilder text = new StringBuilder();
            text.append("助农刮刮乐🎁[").append(prizeName).append("]");
            if (decided != null && !decided.isEmpty()) {
                text.append("#").append(decided);
                if (prizeName.contains("肥")) {
                    text.append("g");
                }
            } else {
                int prizeNum = prizeVO.optInt("prizeNum", 1);
                if (prizeNum > 1) {
                    text.append("*").append(prizeNum);
                }
            }
            Log.farm(text.toString());
        } catch (Throwable t) {
            Log.err(TAG, "logSupportAgriPrize err:", t);
        }
    }

    /** 列表状态探针：重拉农场抽抽乐任务列表，按 sceneCode+taskType 匹配该任务当前状态。 */
    private static TaskAttemptPolicy.ProbeResult probeOrchardChouChouLeStatus(String activitySceneCode,
                                                                             String taskSceneCode, String taskType) {
        // 状态在 taskBaseInfo 子对象内
        return TaskAttemptPolicy.probeByList(TAG,
                () -> AntOrchardRpcCall.listTaskantorchard(activitySceneCode + "_TASK", "antorchard"),
                "taskInfoList",
                jo -> MessageUtil.checkSuccess(TAG, jo),
                taskInfo -> {
                    JSONObject taskBaseInfo = taskInfo.optJSONObject("taskBaseInfo");
                    if (taskBaseInfo == null
                            || !taskSceneCode.equals(taskBaseInfo.optString("sceneCode"))
                            || !taskType.equals(taskBaseInfo.optString("taskType"))) {
                        return null;
                    }
                    return taskBaseInfo.optString("taskStatus");
                });
    }

    private void orchardChouChouLeScene(String activityId, String drawScenename, String sceneCode) {
        try {
            boolean doublecheck;
            int loopCount = 0;
            final int MAX_LOOP = 7;
            do {
                doublecheck = false;
                String listRes = AntOrchardRpcCall.listTaskantorchard(sceneCode + "_TASK", "antorchard");
                JSONObject listTask = new JSONObject(listRes);
                if (!MessageUtil.checkSuccess(TAG, listTask)) {
                    break;
                }
                JSONArray taskList = listTask.optJSONArray("taskInfoList");
                if (taskList == null) {
                    break;
                }
                for (int i = 0; i < taskList.length(); i++) {
                    JSONObject taskInfo = taskList.optJSONObject(i);
                    if (taskInfo == null) {
                        continue;
                    }
                    JSONObject taskBaseInfo = taskInfo.optJSONObject("taskBaseInfo");
                    if (taskBaseInfo == null) {
                        continue;
                    }
                    JSONObject bizInfo = new JSONObject(taskBaseInfo.optString("bizInfo", "{}"));
                    String taskName = bizInfo.optString("title");
                    String taskStatus = taskBaseInfo.optString("taskStatus");
                    String taskType = taskBaseInfo.optString("taskType");
                    String taskSceneCode = taskBaseInfo.optString("sceneCode");
                    JSONObject taskRights = taskInfo.optJSONObject("taskRights");
                    int rightsTimes = taskRights != null ? taskRights.optInt("rightsTimes") : 0;
                    int rightsTimesLimit = taskRights != null ? taskRights.optInt("rightsTimesLimit") : 0;
                    // 黑名单任务跳过（含预置小游戏种子与自动拉黑项）
                    if (OrchardChouChouLeTaskList.getValue().contains(taskName)) {
                        //第2步：黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                        TaskAlternative.handleGameTask(new io.github.daqinshihuang.sesame.model.task.antGame.TaskAlternative.GameTask(
                                "OrchardChouChouLeTaskList", taskName,
                                TaskAlternative.firstNonEmpty(bizInfo.optString("desc"), bizInfo.optString("taskDesc")),
                                TaskAlternative.firstNonEmpty(bizInfo.optString("targetUrl"), bizInfo.optString("taskJumpUrl"),
                                        bizInfo.optString("link")),
                                taskStatus)
                                .bizKey(taskType)
                                .rights(rightsTimes, rightsTimesLimit)
                                .taskRemain(Math.max(0, taskBaseInfo.optInt("taskRequire", 0) - taskBaseInfo.optInt("taskProgress", 0)))
                                .taskPlayType(TaskAlternative.firstNonEmpty(taskBaseInfo.optString("taskPlayType"),
                                        taskBaseInfo.optString("taskProdPlayType")))
                                .taskMode(taskBaseInfo.optString("taskMode"))
                                .taskSceneCode(taskSceneCode)
                                .scene("ORCHARD", "ANTFARM_ORCHARD")
                                .version(TaskAlternative.DEFAULT_VERSION));
                        continue;
                    }

                    // 抽抽乐「攒 N 金豆」三档（CHOUCHOULE_GAME_ZJD*）：进度型任务，
                    // 进度达标后由服务端置为 FINISHED，再调 receiveTaskAwardantorchard 领抽奖机会
                    if (taskType.startsWith("CHOUCHOULE_GAME_ZJD")) {
                        handleChouChouLeTier(taskInfo, taskBaseInfo, taskType, taskSceneCode, taskName);
                        continue;
                    }

                    // 抽抽乐限时小游戏（2611CCL_GAME_ZH_*）：走厂商真实上报，回查落账后领奖
                    if (taskType.startsWith("2611CCL_GAME_ZH_")) {
                        handleChouChouLeGameTask(bizInfo, taskBaseInfo, taskType, taskSceneCode);
                        continue;
                    }

                    // 已完成任务领取奖励（如每日签到）
                    if ("FINISHED".equals(taskStatus)) {
                        TimeUtil.sleep(2000);
                        String awardRes = AntOrchardRpcCall.receiveDrawTaskAwardantorchard(taskSceneCode, taskType);
                        JSONObject sginRes = new JSONObject(awardRes);
                        if (MessageUtil.checkSuccess(TAG, sginRes)) {
                            int incAwardCount = sginRes.optInt("incAwardCount", 0);
                            Log.farm("农场抽抽乐🎖️[" + taskName + "]获得抽奖*" + incAwardCount);
                            if (rightsTimesLimit - rightsTimes > 0) {
                                doublecheck = true;
                            }
                        } else {
                            // 领奖响应失败：先按列表复核"已领到"；未确认也不拉黑——
                            // 这是已获得的奖励（任务已完成），临时失败下轮重试即可，拉黑会让它 3 天不再领
                            boolean received = TaskAward.confirmReceivedOrBlackList("农场抽抽乐🎖️",
                                    k -> probeOrchardChouChouLeStatus(sceneCode, taskSceneCode, taskType), taskName,
                                    taskName, null, msg -> Log.farm(msg));
                            if (!received) {
                                Log.farm("农场抽抽乐🎖️[" + taskName + "]#领奖失败，下轮重试");
                            }
                        }
                    } else if ("TODO".equals(taskStatus)) {
                        // 报完成之前先按任务形态伪造真实行为：游戏类伪造游玩、浏览计时类等够时长，
                        // 无可伪造形态（签到/外跳/进度计数）则直接交报完成与统一策略处理
                        AntOrchardDrawTaskForge.forgeBehavior(taskBaseInfo, taskName);
                        // 一次补齐：同一轮内按剩余次数连做，打满即止（与庄园抽抽乐同一形态）
                        int remain = rightsTimesLimit > 0 ? rightsTimesLimit - rightsTimes : 1;
                        if (remain <= 0) {
                            continue;
                        }
                        for (int cnt = 0; cnt < remain; cnt++) {
                            TaskAttemptPolicy.Site chouChouLeSite = new TaskAttemptPolicy.Site(
                                    "OrchardChouChouLeTaskList", "农场抽抽乐",
                                    taskType, taskSceneCode,
                                    (k) -> probeOrchardChouChouLeStatus(sceneCode, taskSceneCode, taskType))
                                    // 本家值：ORCHARD + ANTFARM_ORCHARD
                                    .withScene("ORCHARD").withSource("ANTFARM_ORCHARD");
                            if (cnt < remain - 1) {
                                // 多档里程碑的中间档：列表要打满才变完成，列表复核会误判"未完成"、挡住下一档
                                chouChouLeSite = chouChouLeSite.withTrustResponse();
                            }
                            Outcome outcome = TaskAttemptPolicy.handle(
                                    "orchard::chouchoule::" + taskSceneCode + "/" + taskType
                                            + "#" + (rightsTimes + cnt) + "@" + loopCount,
                                    taskName, null,
                                    () -> attemptChouChouLeFinish(taskSceneCode, taskType, taskName), Log::farm,
                                    chouChouLeSite);
                            if (outcome == Outcome.DONE || outcome == Outcome.TRIGGERED
                                    || outcome == Outcome.AWARDED) {
                                doublecheck = true;
                            }
                            // 做不了就收手，不再空转剩余次数
                            if (outcome == Outcome.UNABLE || outcome == Outcome.TRIED_TODAY
                                    || outcome == Outcome.SKIPPED) {
                                break;
                            }
                            TimeUtil.sleep(1000);
                        }
                    }
                }
            } while (doublecheck && ++loopCount < MAX_LOOP);

            // 同步抽奖次数
            AntOrchardRpcCall.drawSyncantorchard(activityId, "taskaward");

            // 抽奖
            final int MAX_DRAW_LOOP = 30;
            JSONObject jo = new JSONObject(AntOrchardRpcCall.enterDrawActivityantorchard(activityId, sceneCode, "antorchard"));
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                return;
            }
            JSONObject drawAsset = jo.optJSONObject("drawAsset");
            if (drawAsset == null) {
                return;
            }
            int blance = drawAsset.optInt("blance", 0);
            int drawLoop = 0;
            while (blance > 0 && ++drawLoop <= MAX_DRAW_LOOP) {
                jo = new JSONObject(AntOrchardRpcCall.drawantorchard(activityId, sceneCode, "antorchard", userId));
                if (MessageUtil.checkSuccess(TAG, jo)) {
                    drawAsset = jo.optJSONObject("drawAsset");
                    if (drawAsset == null) {
                        break;
                    }
                    blance = drawAsset.optInt("blance", 0);
                    JSONObject prizeVO = jo.optJSONObject("prizeVO");
                    String prizeName = prizeVO != null ? prizeVO.optString("prizeName", "未知") : "未知";
                    Log.farm("农场抽抽乐🎰️[" + drawScenename + "]抽奖:" + prizeName);
                    FarmFertilizerStats.addFromPrize(prizeVO);
                    TimeUtil.sleep(2000);
                } else {
                    break;
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "orchardChouChouLeScene err:", t);
        }
    }

    /**
     * 抽抽乐「攒 N 金豆」三档（CHOUCHOULE_GAME_ZJD*）：进度型任务。
     * <p>
     * {@code taskProgress} 是已领取的金豆数、{@code taskRequire} 是阈值；
     * 进度够了服务端才把状态置为 FINISHED，置为 FINISHED 后还要再调
     * {@code receiveTaskAwardantorchard} 才拿到抽奖机会。
     * 进度已达标但状态尚未结算时，最多等 6 轮 × 1.5 秒再领。
     */
    private void handleChouChouLeTier(JSONObject taskInfo, JSONObject taskBaseInfo, String taskType,
                                      String taskSceneCode, String taskName) {
        try {
            int progress = taskBaseInfo.optInt("taskProgress", 0);
            int require = taskBaseInfo.optInt("taskRequire", 0);
            String taskStatus = taskBaseInfo.optString("taskStatus");
            JSONObject rights = taskInfo.optJSONObject("taskRights");
            int awardCount = rights == null ? 0 : rights.optInt("awardCount", 0);
            if ("RECEIVED".equals(taskStatus) || "COMPLETED".equals(taskStatus)) {
                return;
            }
            Log.farm("农场抽抽乐🎯[" + taskName + "]进度=" + progress + "/" + require
                    + " 状态=" + taskStatus + " 机会=" + awardCount);
            boolean claimable = "FINISHED".equals(taskStatus) || "TO_RECEIVE".equals(taskStatus);
            if (!claimable && progress < require) {
                // 进度不够，等下一轮再来看
                return;
            }
            for (int attempt = 0; attempt < 6; attempt++) {
                JSONObject award = new JSONObject(
                        AntOrchardRpcCall.receiveTaskAwardantorchard(taskType, taskSceneCode));
                if (MessageUtil.checkResultCode(TAG, award) && MessageUtil.checkSuccess(TAG, award)) {
                    Log.farm("农场抽抽乐🎁领取[" + taskName + "]成功，抽奖机会+" + awardCount);
                    return;
                }
                if (attempt < 5) {
                    TimeUtil.sleep(1500);
                }
            }
            Log.farm("农场抽抽乐🎁领取[" + taskName + "]重试 6 次仍未成功，放弃这一档");
        } catch (Throwable t) {
            Log.err(TAG, "handleChouChouLeTier err:", t);
        }
    }

    /**
     * 抽抽乐限时小游戏（2611CCL_GAME_ZH_*）：厂商上报 → 轮询落账 → 领奖。
     * <p>
     * 这类任务的进度由厂商服务器记账，客户端发 finishTask 无效；
     * 已在静态适配表里的游戏直接按动作码上报，未适配的只能真人玩一次后由模块领奖。
     */
    private void handleChouChouLeGameTask(JSONObject bizInfo, JSONObject taskBaseInfo, String taskType,
                                          String taskSceneCode) {
        String title = bizInfo.optString("title", taskType);
        String targetUrl = bizInfo.optString("targetUrl", "");
        String desc = bizInfo.optString("desc", "");
        String taskStatus = taskBaseInfo.optString("taskStatus");
        try {
            if ("RECEIVED".equals(taskStatus) || "COMPLETED".equals(taskStatus)) {
                return;
            }
            if ("FINISHED".equals(taskStatus) || "TO_RECEIVE".equals(taskStatus)) {
                claimChouChouLeAward(taskType, taskSceneCode, title);
                return;
            }
            if (Status.hasFlagToday("GoldenBean::chouchoule_game_" + taskType)) {
                return;
            }
            String appId = "";
            String channel = "";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]appId=(\\d+)").matcher(targetUrl);
            if (m.find()) {
                appId = m.group(1);
            }
            m = java.util.regex.Pattern.compile("channel%3[Dd](\\w+)").matcher(targetUrl);
            if (m.find()) {
                channel = m.group(1);
            }
            if (appId.isEmpty() || !MiniGameVendorReporter.supports(appId)) {
                Log.farm("农场抽抽乐🎮[" + title + "]#厂商未适配，需真人玩一次");
                Status.flagToday("GoldenBean::chouchoule_game_" + taskType);
                return;
            }
            String action = MiniGameVendorReporter.resolveAction(appId, desc);
            if (action == null || action.isEmpty()) {
                action = MiniGameVendorReporter.resolveAction(appId, title);
            }
            if (action == null || action.isEmpty()) {
                Log.farm("农场抽抽乐🎮[" + title + "]#任务描述匹配不到 actionCode");
                Status.flagToday("GoldenBean::chouchoule_game_" + taskType);
                return;
            }
            int every = Math.max(1, MiniGameTaskTable.everyOf(appId, action));
            int times = 1;
            java.util.regex.Matcher dm = java.util.regex.Pattern.compile("(\\d+)次").matcher(desc);
            if (dm.find()) {
                times = Math.max(1, Integer.parseInt(dm.group(1)) / every);
            }
            Log.farm("农场抽抽乐🎮[" + title + "]厂商上报 action=" + action + " 次数=" + times
                    + " 渠道=" + channel + " appId=" + appId);
            boolean ok = MiniGameVendorReporter.report(appId, title, channel, action, times, "GoldenBeansTaskList");
            if (!ok) {
                Log.farm("农场抽抽乐🎮[" + title + "]#厂商上报失败（详情见 debug 日志）");
                return;
            }
            Status.flagToday("GoldenBean::chouchoule_game_" + taskType);
            // 上报即时落账的厂商族：轮询 4 轮，状态变为已完成即领奖
            for (int round = 1; round <= 4; round++) {
                TimeUtil.sleep(3000);
                String status = queryChouChouLeStatus(taskType);
                Log.farm("农场抽抽乐🔄[" + title + "]回查第" + round + "轮 状态=" + status);
                if ("FINISHED".equals(status) || "TO_RECEIVE".equals(status) || "COMPLETED".equals(status)) {
                    claimChouChouLeAward(taskType, taskSceneCode, title);
                    return;
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleChouChouLeGameTask err:", t);
        }
    }

    /** 重查抽抽乐单个任务状态（TODO/FINISHED/RECEIVED/…） */
    private static String queryChouChouLeStatus(String taskType) {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardDrawListTask());
            JSONArray list = jo.optJSONArray("taskInfoList");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    JSONObject base = item == null ? null : item.optJSONObject("taskBaseInfo");
                    if (base != null && taskType.equals(base.optString("taskType"))) {
                        return base.optString("taskStatus");
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "queryChouChouLeStatus err:", t);
        }
        return "";
    }

    /** 领取抽抽乐任务奖励 */
    private static void claimChouChouLeAward(String taskType, String sceneCode, String title) {
        try {
            JSONObject award = new JSONObject(
                    AntOrchardRpcCall.receiveTaskAwardantorchard(taskType, sceneCode));
            if (MessageUtil.checkResultCode(TAG, award)) {
                Log.farm("农场抽抽乐🎁[" + title + "]#领取成功");
            }
        } catch (Throwable t) {
            Log.err(TAG, "claimChouChouLeAward err:", t);
        }
    }

    /**
     * 检查农场是否已开启
     */
    /** 自动换种开关 */
    private boolean changeSeedEnabled() {
        try {
            return Boolean.TRUE.equals(orchardAutoChangeSeed.getValue());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 换种判定 + 成功后的状态清理，四个检测点共用（进园 / 浇前 / 浇后 / 轮末）。
     */
    private boolean tryChangeSeed(String where) {
        if (!changeSeedEnabled() || orchardCanExchange) {
            return false;
        }
        if (teamRole != ROLE_CAPTAIN) {
            return false;
        }
        try {
            if (!OrchardChangeSeed.changeSeedIfNeeded(true, curSeedLevel, curSeedTotalValue,
                    curSeedPercent, curSeedValue, curSeedPrice, curSeedName, curSeedCode,
                    10, curCanChangeSeed)) {
                return false;
            }
        } catch (Throwable t) {
            Log.i(TAG, "tryChangeSeed err(" + where + "): " + t);
            return false;
        }
        fertilizerProgress = 0;
        curSeedTotalValue = 0;
        curSeedPercent = 0.0d;
        curSeedLevel = -1;
        curSeedValue = "";
        curSeedPrice = -1;
        curSeedCode = "";
        curSeedName = "";
        return true;
    }

    /**
     * 队员是否该停施肥：队长换种开关开、确认是队员、20-30元档、等级≥12、进度≥30%。
     * 角色未知时不停，宁可浇过也不原地等。
     */
    private boolean memberShouldWait() {
        if (!changeSeedEnabled() || teamRole != ROLE_MEMBER) {
            return false;
        }
        if (orchardCanExchange) {
            return false;
        }
        if (!OrchardChangeSeed.reachChangeLevel(curSeedLevel)) {
            return false;
        }
        if (OrchardChangeSeed.tierOfCurrent(curSeedValue, curSeedPrice) != 20) {
            return false;
        }
        if (!OrchardChangeSeed.inChangeWindow(curSeedTotalValue, curSeedPercent)) {
            return false;
        }
        if (curCanChangeSeed != null && !curCanChangeSeed) {
            return false;
        }
        return true;
    }

    /** 施肥次数配置：219=道具突破219，204=边界突破204，其余按1-200普通模式。
     *  优先读账号快照（snapshotSpreadConfig）避免切号时配置串扰；快照未就绪回退实时配置。 */
    private int configuredSpreadCount() {
        if (spreadCfgCountLimit > 0) {
            return spreadCfgCountLimit;
        }
        Integer limit = orchardSpreadManureCount.getValue();
        return limit == null ? 0 : Math.max(limit, 0);
    }

    private boolean isBreakthrough219Mode() {
        return configuredSpreadCount() == BREAKTHROUGH_219_TARGET;
    }

    /** 普通模式下的次数上限（1-200；204/219 特殊档也按 200 处理余额宝场景） */
    private int normalSpreadLimit() {
        int times = configuredSpreadCount();
        if (times == BREAKTHROUGH_219_TARGET || times == BREAKTHROUGH_204_TARGET) {
            return MAIN_SPREAD_DAILY_LIMIT;
        }
        return Math.min(times, MAIN_SPREAD_DAILY_LIMIT);
    }

    /** 复查主账号真实剩余施肥次数，查询失败返回 Integer.MIN_VALUE */
    private int queryMainLeftTimes() {
        try {
            String s = AntOrchardRpcCall.orchardSyncIndex();
            if (s == null || s.isEmpty()) {
                return Integer.MIN_VALUE;
            }
            JSONObject jo = new JSONObject(s);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return Integer.MIN_VALUE;
            }
            JSONObject info = jo.optJSONObject("farmMainAccountInfo");
            if (info == null) {
                return Integer.MIN_VALUE;
            }
            return info.optInt("wateringLeftTimes", Integer.MIN_VALUE);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    /** 219 道具模式是否应为道具保留最后 1 次施肥 */
    private boolean reserveLastWateringFor219() {
        if (!isBreakthrough219Mode() || Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE)) {
            return false;
        }
        int left = queryMainLeftTimes();
        return left != Integer.MIN_VALUE && left <= 1;
    }

    /** 219 模式下把限时挑战的补施次数裁剪到至少给道具留 1 次 */
    private int limitSpreadTimesFor219(int need) {
        if (!isBreakthrough219Mode() || Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE)) {
            return need;
        }
        int left = queryMainLeftTimes();
        if (left == Integer.MIN_VALUE) {
            return need;
        }
        return Math.min(need, Math.max(0, left - 1));
    }

    private boolean checkOrchardOpen() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }

            if (!jo.optBoolean("userOpenOrchard")) {
                getEnableField().setValue(false);
                Log.record("请先开启芭芭农场！");
                return false;
            }

            // 处理七日礼包
            if (jo.has("lotteryPlusInfo")) {
                drawLotteryPlus(jo.getJSONObject("lotteryPlusInfo"));
            }

            //获取场景列表
            initPlantScene(jo);

            // 处理可用场景列表
            handleEnableScenes(jo);

            // 处理淘宝数据（果树状态）
            handleTaobaoData(jo.getString("taobaoData"));

            // 队伍角色判定（三态）：teamMembers 里 self=true 的那位是队长还是队员
            teamRole = ROLE_UNKNOWN;
            JSONArray teamMembers = jo.optJSONArray("teamMembers");
            if (teamMembers != null) {
                for (int i = 0; i < teamMembers.length(); i++) {
                    JSONObject member = teamMembers.optJSONObject(i);
                    if (member != null && member.optBoolean("self", false)) {
                        if (member.has("captain")) {
                            teamRole = member.optBoolean("captain", false) ? ROLE_CAPTAIN : ROLE_MEMBER;
                        }
                        break;
                    }
                }
            }
            if (teamRole == ROLE_UNKNOWN) {
                if (Status.hasFlagToday(OrchardTeamIntimacy.roleTag(true, userId))) {
                    teamRole = ROLE_CAPTAIN;
                } else if (Status.hasFlagToday(OrchardTeamIntimacy.roleTag(false, userId))) {
                    teamRole = ROLE_MEMBER;
                }
            }

            // 处理金蛋
            if (drawGameCenterAward.getValue()) {
                JSONObject goldenEggInfo = jo.optJSONObject("goldenEggInfo");
                if (goldenEggInfo != null) {
                    int unsmashedGoldenEggs = goldenEggInfo.optInt("unsmashedGoldenEggs");
                    int limit = goldenEggInfo.optInt("goldenEggLimit");
                    int smashed = goldenEggInfo.optInt("smashedGoldenEggs");

                    if (unsmashedGoldenEggs > 0) {
                        // 现成的蛋先砸了
                        smashedGoldenEgg(unsmashedGoldenEggs);
                    } else {
                        int remain = limit - smashed;
                        if (remain > 0) {
                            GameTask.Orchard_ncscc.report("农场", remain);
                        }
                    }
                }
                queryOptionalPlay();
            }
            // 回访奖励：组件入口 patch9Visit 探测 canCollect/needManualReceive，每天一次
            OrchardVisitAward.claim(userId);

            return true;
        } catch (Throwable t) {
            Log.err(TAG, "orchardIndex err:", t);
            return false;
        }
    }

    //乐园限定活动
    private void queryOptionalPlay() {
        try {
            // 每个任务的每个阶段（taskType#rightsTimes）每轮最多动作一次：
            // 同一阶段重复动作会白跑，但阶段推进（领取后 rightsTimes 递增）要允许再做，故去重键带序号与轮次
            Set<String> attempted = new HashSet<>();
            int round = 0;
            while (round++ < MAX_OPTIONAL_PLAY_ROUNDS) {
                JSONObject jo = new JSONObject(AntOrchardRpcCall.queryOptionalPlay());
                if (!MessageUtil.checkSuccess(TAG, jo)) {
                    return;
                }
                if (!jo.has("taskTriggerPlayInfo")) {
                    return;
                }
                JSONObject taskTriggerPlayInfo = jo.optJSONObject("taskTriggerPlayInfo");
                if (taskTriggerPlayInfo == null || !taskTriggerPlayInfo.has("taskList")) {
                    return;
                }
                JSONArray taskList = taskTriggerPlayInfo.getJSONArray("taskList");
                // 本轮是否还有新的动作，没有就收工
                boolean progressed = false;

                for (int j = 0; j < taskList.length(); j++) {
                    JSONObject task = taskList.getJSONObject(j);
                    String taskType = task.optString("taskType");
                    String taskStatus = task.optString("taskStatus");
                    String sceneCode = task.optString("sceneCode");
                    String groupId = task.optString("groupId");
                    int alreadyReceiveAwardCount = task.optInt("alreadyReceiveAwardCount");
                    int awardCount = task.optInt("awardCount");
                    int awardCountForReceive = awardCount - alreadyReceiveAwardCount;
                    int rightsTimesLimit = task.optInt("rightsTimesLimit");
                    int rightsTimes = task.optInt("rightsTimes");
                    JSONObject bizInfo = task.optJSONObject("bizInfo");
                    if (bizInfo == null) {
                        continue;
                    }
                    String title = bizInfo.optString("title");
                    // 去重键带轮次与阶段序号：同一轮内同阶段只动作一次（防重复请求），
                    // 但下一轮可再试——服务端状态推进有延迟，跨轮仍可能落到新阶段
                    String attemptKey = taskType + "#" + rightsTimes + "@" + round;

                    // 已完成待领：领奖。已领满（awardCountForReceive<=0）不再重复请求。
                    // 领奖必须放在黑名单检查之前：黑名单只表示"不再尝试完成"，不应阻止领取已完成任务的奖励。
                    // 原顺序（黑名单在前）会让"每日砸金蛋10次"这类已完成(FINISHED)但被拉黑的任务永远领不到奖。
                    if (TaskStatus.FINISHED.name().equals(taskStatus)) {
                        if (awardCountForReceive > 0 && attempted.add(attemptKey + "-award")) {
                            progressed = true;
                            JSONObject joReceived = new JSONObject(AntOrchardRpcCall.receiveTaskAwardantorchard(
                                    awardCountForReceive, sceneCode, taskType));
                            if (MessageUtil.checkSuccess(TAG, joReceived)) {
                                int incAwardCount = joReceived.optInt("incAwardCount");
                                JSONObject taskConfigResultVO = joReceived.optJSONObject("taskConfigResultVO");
                                String awardType = taskConfigResultVO == null
                                        ? "能量" : taskConfigResultVO.optString("awardType", "能量");
                                Log.farm("农场乐园🎖️领取[" + title + "]奖励[" + awardType + "*" + incAwardCount + "]");
                            } else {
                                // 领奖收口：先按任务列表复核"已领到"，未确认才交自动拉黑
                                TaskAward.confirmReceivedOrBlackList("农场乐园🎖️",
                                        k -> probeOrchardOptionalPlayStatus(sceneCode, taskType), taskType, title,
                                        () -> MessageUtil.checkResultCodeAndMarkTaskBlackList(
                                                "AntOrchardTaskList", title, joReceived),
                                        msg -> Log.farm(msg));
                            }
                        }
                        continue;
                    }

                    // 黑名单任务跳过（只拦截待完成任务的申报；领奖已在上面处理，不受黑名单影响）
                    if (AntOrchardTaskList.getValue().contains(title)) {
                        continue;
                    }
                    // 底线：交易/支付/充值类一律不申报、一次即永久拉黑，绝不伪造
                    if (TaskAlternative.isTransactionTask(taskType)
                            || TaskAlternative.isTransactionTask(groupId)
                            || TaskAlternative.isTransactionTask(sceneCode)) {
                        MessageUtil.MarkTaskBlackListPermanent("AntOrchard", "AntOrchardTaskList",
                                "农场乐园限定任务", title);
                        Log.farm("农场乐园⏭️交易/履约类[" + title + "]#不申报，已永久拉黑");
                        continue;
                    }

                    // 待完成 / 多阶段未满：上报完成
                    if (TaskStatus.TODO.name().equals(taskStatus) || rightsTimes < rightsTimesLimit) {
                        if (!attempted.add(attemptKey)) {
                            continue;
                        }
                        String label = rightsTimesLimit > 1
                                ? title + "(" + (rightsTimes + 1) + "/" + rightsTimesLimit + ")" : title;
                        // key 必须带档位：多次任务每推进一档都是新的尝试，不带档位会让第一档落下的
                        // 当日标记把后续档位全挡下、任务停在第一档。单次任务保持原 key，语义不变。
                        String policyKey = "orchard::optionalplay::" + sceneCode + "/" + taskType
                                + (rightsTimesLimit > 1 ? "#" + rightsTimes : "");
                        // 走统一策略：400000040 时由 TaskAttemptPolicy 代为 doFarmTask 伪申报，
                        // 裸调 finishTask 会把 UNSUPPORTED 吞成 false，兜底永不触发
                        TaskAttemptPolicy.Site playSite = new TaskAttemptPolicy.Site(
                                "AntOrchardTaskList", "农场乐园限定任务",
                                taskType, sceneCode, TaskAlternative.DEFAULT_VERSION, null,
                                (k) -> probeOrchardOptionalPlayStatus(sceneCode, taskType),
                                (k) -> probeOrchardOptionalPlayExhausted(sceneCode, taskType))
                                .withScene("ORCHARD").withSource("ANTFARM_ORCHARD");
                        if (rightsTimesLimit > 1 && rightsTimes + 1 < rightsTimesLimit) {
                            // 多档里程碑的中间档（这次做完还有余量）：列表要打满才变完成，
                            // 列表复核会把它误判"未完成"，进而挡住后续档位
                            playSite = playSite.withTrustResponse();
                        }
                        Outcome outcome = TaskAttemptPolicy.handle(
                                policyKey, label, null,
                                () -> attemptFinishOptionalPlayTask(sceneCode, taskType, label), Log::farm,
                                playSite);
                        // 被当日标记挡下（已试过）不算推进，否则每轮都白转一遍
                        if (outcome != Outcome.TRIED_TODAY && outcome != Outcome.SKIPPED) {
                            progressed = true;
                        }
                    }
                }

                // 一整轮里既无可领也无可做：可重复任务已打满次数，收工
                if (!progressed) {
                    break;
                }
                // 服务端状态推进有延迟，留出落态时间再重拉
                TimeUtil.sleep(1500);
            }
        } catch (Throwable th) {
            Log.err(TAG, "queryOptionalPlay err:", th);
        }
    }

    /**
     * 乐园限定任务单轮最大重拉次数：正常由「本轮无任何可执行/可领取动作」提前收工，
     * 此上限只防服务端恒回 TODO 时死循环。
     */
    private static final int MAX_OPTIONAL_PLAY_ROUNDS = 12;

    /** 乐园限定任务完成上报：{@code com.alipay.antieptask.finishTaskantorchard}。 */
    private Outcome attemptFinishOptionalPlayTask(String sceneCode, String taskType, String label) {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.finishTaskantorchard(taskType, sceneCode));
            MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", label, jo);
            TimeUtil.sleep(500);
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.farm("农场乐园🧾️完成[" + label + "]");
                return Outcome.DONE;
            }
            if (MessageUtil.isRetryable(jo) || MessageUtil.isServerBusy(jo)) {
                return Outcome.RETRY;
            }
            // 400000040 不支持 rpc 调用 → 交回统一策略代为伪申报
            if (TaskAlternative.hit(jo, sceneCode)) {
                return Outcome.UNSUPPORTED;
            }
            return Outcome.UNABLE;
        } catch (Throwable t) {
            Log.err(TAG, "attemptFinishOptionalPlayTask err:", t);
        }
        return Outcome.RETRY;
    }

    /** 丰收礼包探针：重拉 {@code orchardIndex}，读 {@code spreadManureActivity.spreadManureStage.status}。 */
    private TaskAttemptPolicy.ProbeResult probeSpreadManureStageStatus() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return TaskAttemptPolicy.ProbeResult.UNKNOWN;
            }
            JSONObject activity = jo.optJSONObject("spreadManureActivity");
            JSONObject stage = activity == null ? null : activity.optJSONObject("spreadManureStage");
            if (stage == null) {
                return TaskAttemptPolicy.ProbeResult.GONE;
            }
            // 仍为 FINISHED = 未领到；离开 FINISHED = 已领
            return "FINISHED".equals(stage.optString("status"))
                    ? TaskAttemptPolicy.ProbeResult.FINISHED : TaskAttemptPolicy.ProbeResult.RECEIVED;
        } catch (Throwable t) {
            Log.err(TAG, "probeSpreadManureStageStatus err:", t);
            return TaskAttemptPolicy.ProbeResult.UNKNOWN;
        }
    }

    /** 肥料任务领奖探针：重拉 {@code orchardListTask}，按 taskId 找该任务状态。 */
    private TaskAttemptPolicy.ProbeResult probeOrchardTaskAwardStatus(String taskId) {
        return TaskAttemptPolicy.probeByList(TAG, AntOrchardRpcCall::orchardListTask, "taskList",
                jo -> MessageUtil.checkResultCode(TAG, jo),
                task -> taskId.equals(task.optString("taskId")) ? task.optString("taskStatus") : null);
    }

    /** 限时挑战广告子任务完成上报：{@code com.alipay.antiep.finishTask}。 */
    private Outcome attemptLimitedTimeVisit(String sceneCode, String childTaskId) {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.finishTask(sceneCode, childTaskId));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.farm("农场限时挑战🧾[完成广告任务]");
                return Outcome.DONE;
            }
            if (MessageUtil.isRetryable(jo) || MessageUtil.isServerBusy(jo)) {
                return Outcome.RETRY;
            }
            // 400000040 不支持 rpc 调用 → 交回统一策略代为伪申报
            if (TaskAlternative.hit(jo, sceneCode)) {
                return Outcome.UNSUPPORTED;
            }
            return Outcome.UNABLE;
        } catch (Throwable t) {
            Log.err(TAG, "attemptLimitedTimeVisit err:", t);
        }
        return Outcome.RETRY;
    }

    /** 限时挑战子任务探针：重拉 {@code orchardSyncIndex}，按 taskId 找该子任务状态。 */
    private TaskAttemptPolicy.ProbeResult probeLimitedTimeChildStatus(String childTaskId) {
        try {
            JSONObject root = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
            if (!MessageUtil.checkResultCode(TAG, root)) {
                return TaskAttemptPolicy.ProbeResult.UNKNOWN;
            }
            JSONObject challenge = root.optJSONObject("limitedTimeChallenge");
            JSONArray taskArray = challenge == null ? null : challenge.optJSONArray("limitedTimeChallengeTasks");
            if (taskArray == null) {
                return TaskAttemptPolicy.ProbeResult.UNKNOWN;
            }
            for (int i = 0; i < taskArray.length(); i++) {
                JSONObject roundTask = taskArray.optJSONObject(i);
                JSONArray childTasks = roundTask == null ? null : roundTask.optJSONArray("childTaskList");
                for (int j = 0; childTasks != null && j < childTasks.length(); j++) {
                    JSONObject child = childTasks.optJSONObject(j);
                    if (child == null || !childTaskId.equals(child.optString("taskId"))) {
                        continue;
                    }
                    String status = child.optString("taskStatus");
                    if ("FINISHED".equals(status)) {
                        return TaskAttemptPolicy.ProbeResult.FINISHED;
                    }
                    if ("RECEIVED".equals(status)) {
                        return TaskAttemptPolicy.ProbeResult.RECEIVED;
                    }
                    return TaskAttemptPolicy.ProbeResult.TODO;
                }
            }
            return TaskAttemptPolicy.ProbeResult.GONE;
        } catch (Throwable t) {
            Log.err(TAG, "probeLimitedTimeChildStatus err:", t);
            return TaskAttemptPolicy.ProbeResult.UNKNOWN;
        }
    }

    /** 农场抽抽乐完成上报：两条腿互备（{@code finishTaskantorchard} → {@code finishTaskantorchardV2}）。 */
    private Outcome attemptChouChouLeFinish(String taskSceneCode, String taskType, String taskName) {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.finishTaskantorchard(taskType, taskSceneCode));
            if (MessageUtil.checkSuccess(TAG, jo)) {
                Log.farm("农场抽抽乐🧾完成[" + taskName + "]");
                return Outcome.DONE;
            }
            // 互备腿：首选接口对本场景常回 400000040，换另一种调用格式再试
            JSONObject alt = new JSONObject(AntOrchardRpcCall.finishTaskantorchardV2(
                    taskType, taskSceneCode, UserIdMap.getCurrentUid()));
            if (MessageUtil.checkSuccess(TAG, alt)) {
                Log.farm("农场抽抽乐🧾完成[" + taskName + "]");
                return Outcome.DONE;
            }
            MessageUtil.checkResultCodeAndMarkTaskBlackList("OrchardChouChouLeTaskList", taskName, alt);
            if (MessageUtil.isRetryable(alt) || MessageUtil.isServerBusy(alt)) {
                return Outcome.RETRY;
            }
            // 400000040 不支持 rpc 调用 → 交回统一策略代为伪申报
            if (TaskAlternative.hit(alt, taskSceneCode)) {
                return Outcome.UNSUPPORTED;
            }
            return Outcome.UNABLE;
        } catch (Throwable t) {
            Log.err(TAG, "attemptChouChouLeFinish err:", t);
        }
        return Outcome.RETRY;
    }

    /** 打满判据：重拉乐园限定任务列表，读该任务的已做次数是否达上限。 */
    private boolean probeOrchardOptionalPlayExhausted(String sceneCode, String taskType) {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.queryOptionalPlay());
            if (!MessageUtil.checkSuccess(TAG, jo) || !jo.has("taskTriggerPlayInfo")) {
                return false;
            }
            JSONObject playInfo = jo.optJSONObject("taskTriggerPlayInfo");
            JSONArray taskList = playInfo == null ? null : playInfo.optJSONArray("taskList");
            for (int i = 0; taskList != null && i < taskList.length(); i++) {
                JSONObject task = taskList.optJSONObject(i);
                if (task == null || !taskType.equals(task.optString("taskType"))
                        || !sceneCode.equals(task.optString("sceneCode"))) {
                    continue;
                }
                int limit = task.optInt("rightsTimesLimit", 0);
                return limit > 0 && task.optInt("rightsTimes", 0) >= limit;
            }
        } catch (Throwable t) {
            Log.err(TAG, "probeOrchardOptionalPlayExhausted err:", t);
        }
        return false;
    }

    /** 列表状态探针：重拉乐园限定任务列表，按 sceneCode+taskType 匹配该任务当前状态。 */
    private TaskAttemptPolicy.ProbeResult probeOrchardOptionalPlayStatus(String sceneCode, String taskType) {
        // 任务数组嵌在 taskTriggerPlayInfo 内层
        return TaskAttemptPolicy.probeByNestedList(TAG, AntOrchardRpcCall::queryOptionalPlay,
                jo -> MessageUtil.checkSuccess(TAG, jo),
                jo -> {
                    JSONObject playInfo = jo.optJSONObject("taskTriggerPlayInfo");
                    return playInfo == null ? null : playInfo.optJSONArray("taskList");
                },
                task -> taskType.equals(task.optString("taskType")) && sceneCode.equals(task.optString("sceneCode"))
                        ? task.optString("taskStatus") : null);
    }

    public static void initAntOrchardTaskListMap(boolean AutoAntOrchardTaskList, boolean orchardListTask, boolean orchardChouChouLe, boolean AutoOrchardChouChouLeTaskList) {
        try {
            //初始化AntOrchardTaskListMap
            AntOrchardTaskListMap.load();
            // 1. 定义黑名单（需要添加的任务）和白名单（需要移除的任务）
            // 注：浏览/外跳类、下载APP类不再预置拉黑，交由自动拉黑机制判定；
            // 需真实完成或存在风险的（旧衣回收、数码回收）保留
            // 预置黑名单登记在 MessageUtil（单一真相，配置页据此标注"默认"）
            Set<String> blackList = MessageUtil.presetBlackList("AntOrchard", "AntOrchardTaskList");
            // 可继续添加更多黑名单任务

            Set<String> whiteList = new HashSet<>();// 从黑名单中移除该任务
            //whiteList.add("逛一芝麻树");
            // 可继续添加更多白名单任务
            for (String task : blackList) {
                AntOrchardTaskListMap.add(task, task);
            }

            if (orchardListTask) {
                String result = AntOrchardRpcCall.orchardListTask();
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    JSONArray taskArray = jo.optJSONArray("taskList");
                    if (taskArray != null) {
                        for (int i = 0; i < taskArray.length(); i++) {
                            jo = taskArray.optJSONObject(i);
                            if (jo == null) {
                                continue;
                            }
                            JSONObject displayConfig = jo.optJSONObject("taskDisplayConfig");
                            if (displayConfig != null && displayConfig.has("title")) {
                                String title = displayConfig.optString("title", "");
                                if (!title.isEmpty()) {
                                    AntOrchardTaskListMap.add(title, title);
                                }
                            }
                        }
                    }
                }
                //保存任务到配置文件
                AntOrchardTaskListMap.save();
                Log.record("同步任务🉑农芭芭场肥料任务列表");

                //自动按模块初始化设定调整黑名单和白名单
                if (AutoAntOrchardTaskList) {
                    // 初始化黑白名单（使用集合统一操作）
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntOrchard = config.getModelFieldsMap().get("AntOrchard");
                    SelectModelField AntOrchardTaskList = (SelectModelField) AntOrchard.get("AntOrchardTaskList");
                    if (AntOrchardTaskList == null) {
                        return;
                    }

                    // 2~4. 批量写回黑/白名单并保存
                    MessageUtil.syncTaskBlackList("芭芭农场肥料任务", "AntOrchardTaskList", blackList, whiteList, AntOrchardTaskList);
                }
            }

            // ============ 农场抽抽乐任务黑名单初始化 ============
            OrchardChouChouLeTaskListMap.load();
            // 预置黑名单登记在 MessageUtil（单一真相，配置页据此标注"默认"）
            Set<String> chouChouLeBlackList = MessageUtil.presetBlackList("AntOrchard", "OrchardChouChouLeTaskList");
            Set<String> chouChouLeWhiteList = new HashSet<>();
            if (orchardChouChouLe) {
                String res = AntOrchardRpcCall.enterDrawActivityantorchard("", "ANTORCHARD_DRAW_TIMES", "antorchard");
                JSONObject resData = new JSONObject(res);
                if (MessageUtil.checkSuccess(TAG, resData)) {
                    JSONArray drawSceneGroups = resData.optJSONArray("drawSceneGroups");
                    if (drawSceneGroups == null) {
                        JSONObject drawScene = resData.optJSONObject("drawScene");
                        if (drawScene != null) {
                            drawSceneGroups = new JSONArray();
                            drawSceneGroups.put(drawScene);
                        }
                    }
                    if (drawSceneGroups != null) {
                        for (int i = 0; i < drawSceneGroups.length(); i++) {
                            JSONObject drawScene = drawSceneGroups.optJSONObject(i);
                            if (drawScene == null) {
                                continue;
                            }
                            JSONObject drawActivity = drawScene.optJSONObject("drawActivity");
                            if (drawActivity == null) {
                                continue;
                            }
                            String sceneCode = drawActivity.optString("sceneCode");
                            String listRes = AntOrchardRpcCall.listTaskantorchard(sceneCode + "_TASK", "antorchard");
                            JSONObject listTask = new JSONObject(listRes);
                            if (MessageUtil.checkSuccess(TAG, listTask)) {
                                JSONArray taskList = listTask.optJSONArray("taskInfoList");
                                if (taskList != null) {
                                    for (int j = 0; j < taskList.length(); j++) {
                                        JSONObject taskInfo = taskList.optJSONObject(j);
                                        if (taskInfo == null) {
                                            continue;
                                        }
                                        JSONObject taskBaseInfo = taskInfo.optJSONObject("taskBaseInfo");
                                        if (taskBaseInfo == null) {
                                            continue;
                                        }
                                        JSONObject bizInfo = new JSONObject(taskBaseInfo.optString("bizInfo", "{}"));
                                        String taskName = bizInfo.optString("title");
                                        if (!taskName.isEmpty()) {
                                            OrchardChouChouLeTaskListMap.add(taskName, taskName);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                OrchardChouChouLeTaskListMap.save();
                Log.record("同步任务🉑农场抽抽乐任务列表");
                if (AutoOrchardChouChouLeTaskList) {
                    ConfigV2 config = ConfigV2.INSTANCE;
                    ModelFields AntOrchardFields = config.getModelFieldsMap().get("AntOrchard");
                    SelectModelField OrchardChouChouLeTaskListField = (SelectModelField) AntOrchardFields.get("OrchardChouChouLeTaskList");
                    if (OrchardChouChouLeTaskListField == null) {
                        return;
                    }
                    MessageUtil.syncTaskBlackList("农场抽抽乐任务", "OrchardChouChouLeTaskList", chouChouLeBlackList, chouChouLeWhiteList, OrchardChouChouLeTaskListField);
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "initAntOrchardTaskListMap err:", t);
        }
    }

    /**
     * 处理可用场景列表
     */

    public static void initPlantScene(JSONObject jo) {
        try {
            JSONArray sceneArray = jo.getJSONArray("enableSwitchSceneList");
            if (sceneArray == null) {
                return;
            }
            PlantSceneIdMap.load();
            for (int i = 0; i < sceneArray.length(); i++) {
                String scene = sceneArray.getString(i);
                PlantSceneIdMap.add(scene, getSceneDisplayName(scene));
            }
            PlantSceneIdMap.save();
        } catch (Throwable t) {
            Log.err(TAG, "initPlantScene err:", t);
        }
    }

    private static String getSceneDisplayName(String scene) {
        switch (scene) {
            case "main": return "果树";
            case "yeb": return "金钱树";
            default: return scene;
        }
    }

    private void handleEnableScenes(JSONObject jo) {
        try {

            JSONArray sceneArray = jo.getJSONArray("enableSwitchSceneList");
            enableSceneList.clear();
            for (int i = 0; i < sceneArray.length(); i++) {
                String scene = sceneArray.getString(i);
                enableSceneList.add(scene);

                // 主场景处理
                if ("main".equals(scene)) {
                    if (jo.getString("currentPlantScene").equals(scene) || switchPlantScene(PlantScene.main)) {
                        // 处理限时挑战活动
                    }
                }

                // 余额宝场景处理
                if ("yeb".equals(scene)) {
                    JSONObject yebInfo = jo.getJSONObject("yebSceneActivityInfo");
                    if ("NOT_PLANTED".equals(yebInfo.getString("yebSceneStatus"))) {
                        enableSceneList.remove(scene);
                    } else if (yebInfo.optBoolean("revenueNotReceived")) {
                        queryYebRevenueDetail();
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleEnableScenes err:", t);
        }
    }

    /**
     * 处理淘宝数据（果树生长状态）
     */
    private void handleTaobaoData(String taobaoData) {
        // 淘宝侧未返回数据时会传 null / 空串，直接跳过，避免 new JSONObject 抛 "Value null ..."
        if (taobaoData == null || taobaoData.isEmpty() || "null".equals(taobaoData)) {
            return;
        }
        try {
            JSONObject jo = new JSONObject(taobaoData);
            JSONObject gameInfo = jo.optJSONObject("gameInfo");
            if (gameInfo == null) {
                return;
            }
            JSONObject plantInfo = gameInfo.optJSONObject("plantInfo");
            if (plantInfo == null) {
                return;
            }
            JSONObject seedStage = plantInfo.optJSONObject("seedStage");

            // 换种判断依据：当前作物身份 / 等级 / 进度 / 档位
            orchardCanExchange = plantInfo.optBoolean("canExchange", false);
            if (seedStage != null) {
                curSeedCode = seedStage.optString("seedCode", "");
                curSeedName = seedStage.optString("seedName", "");
                curSeedLevel = seedStage.optInt("stageLevel", -1);
                curSeedMaxLevel = seedStage.optInt("stageMaxLevel", -1);
                curSeedValue = seedStage.optString("priceValue", seedStage.optString("seedValue", ""));
                curSeedPercent = seedStage.optDouble("currentLevelProgressPercentage", 0.0d);
                try {
                    String pv = seedStage.optString("virtualValue", seedStage.optString("promotionPriceYuan", ""));
                    curSeedPrice = pv.isEmpty() ? -1 : Double.parseDouble(pv.trim());
                } catch (Throwable ignored) {
                    curSeedPrice = -1;
                }
            }
            JSONObject changeSeedInfo = gameInfo.optJSONObject("changeSeedInfo");
            if (changeSeedInfo != null && changeSeedInfo.has("canChangeSeed")) {
                curCanChangeSeed = changeSeedInfo.optBoolean("canChangeSeed", false);
            }

            // 检查是否可兑换
            if (plantInfo.getBoolean("canExchange")) {
                if (!Status.hasFlagToday("Orchard::exchangeNotice")) {
                    Log.i("农场果树似乎可以兑换了！");
                    Toast.show("芭芭农场果树似乎可以兑换了！");
                    Status.flagToday("Orchard::exchangeNotice", userId);
                }
            }
            // 更新施肥进度
            if (seedStage != null && seedStage.has("totalValue")) {
                fertilizerProgress = seedStage.getInt("totalValue");
                curSeedTotalValue = fertilizerProgress;
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleTaoBaoData err:", t);
        }
    }

    private void logOrchardDashboard() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                Log.info("芭芭农场🌳[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "]首页查询失败");
                return;
            }
            Integer happyPoint = null;
            Integer wateringLeftTimes = null;
            String seedName = "";
            String seedSubTitle = "";
            String stageName = "";
            Integer stageLevel = null;
            Integer stageMaxLevel = null;
            Integer currentProgress = null;
            Integer totalProgress = null;
            Integer exchangeCount = null;
            Boolean canExchange = null;
            Integer smashedEggs = null;
            Integer eggLimit = null;
            Integer unsmashedEggs = null;
            JSONObject goldenEggInfo = jo.optJSONObject("goldenEggInfo");
            if (goldenEggInfo != null) {
                if (goldenEggInfo.has("smashedGoldenEggs")) smashedEggs = goldenEggInfo.optInt("smashedGoldenEggs");
                if (goldenEggInfo.has("goldenEggLimit")) eggLimit = goldenEggInfo.optInt("goldenEggLimit");
                if (goldenEggInfo.has("unsmashedGoldenEggs")) unsmashedEggs = goldenEggInfo.optInt("unsmashedGoldenEggs");
            }
            String taobaoDataStr = jo.optString("taobaoData", "");
            if (!taobaoDataStr.isEmpty()) {
                JSONObject taobaoData = new JSONObject(taobaoDataStr);
                JSONObject gameInfo = taobaoData.optJSONObject("gameInfo");
                if (gameInfo != null) {
                    JSONObject accountInfo = gameInfo.optJSONObject("accountInfo");
                    if (accountInfo != null) {
                        if (accountInfo.has("happyPoint")) happyPoint = accountInfo.optInt("happyPoint");
                        if (accountInfo.has("wateringLeftTimes")) wateringLeftTimes = accountInfo.optInt("wateringLeftTimes");
                    }
                    JSONObject plantInfo = gameInfo.optJSONObject("plantInfo");
                    if (plantInfo != null) {
                        if (plantInfo.has("canExchange")) canExchange = plantInfo.optBoolean("canExchange");
                        if (plantInfo.has("exchangeCount")) exchangeCount = plantInfo.optInt("exchangeCount");
                        JSONObject seedStage = plantInfo.optJSONObject("seedStage");
                        if (seedStage != null) {
                            seedName = seedStage.optString("seedName", "");
                            seedSubTitle = seedStage.optString("seedSubTitle", "");
                            stageName = seedStage.optString("stageName", "");
                            if (seedStage.has("stageLevel")) stageLevel = seedStage.optInt("stageLevel");
                            if (seedStage.has("stageMaxLevel")) stageMaxLevel = seedStage.optInt("stageMaxLevel");
                            if (seedStage.has("currentProgress")) currentProgress = seedStage.optInt("currentProgress");
                            if (seedStage.has("totalProgress")) totalProgress = seedStage.optInt("totalProgress");
                        }
                    }
                }
            }
            String exchangeText = canExchange == null ? " " : (canExchange ? "可兑换(已兑" + Log.n(exchangeCount) + "次)" : "未成熟");
            Log.info("芭芭农场🌳[" + UserIdMap.getShowName(UserIdMap.getCurrentUid()) + "][" + seedName + seedSubTitle + "]"
                    + stageName + "(" + Log.n(stageLevel) + "/" + Log.n(stageMaxLevel) + "级)进度"
                    + Log.n(currentProgress) + "/" + Log.n(totalProgress) + ";肥料" + Log.n(happyPoint)
                    + ";今日可施肥" + Log.n(wateringLeftTimes) + "次;金蛋" + Log.n(smashedEggs) + "/"
                    + Log.n(eggLimit) + "(待砸" + Log.n(unsmashedEggs) + ");" + exchangeText + ";");
        } catch (Throwable t) {
            Log.i(TAG, "logOrchardDashboard err: " + t.getMessage());
        }
    }

    /**
     * 农场施肥逻辑
     */
    private void orchardSpreadManure() {
        try {
            resetSpreadStatIfNewDay();
            spreadLimitLoggedThisRun = false;
            spreadShortageLoggedThisRun = false;
            spreadHappyPoint = -1;
            spreadWateringCost = -1;
            breakthrough219TriedThisRun = false;
            // 轮次上限兜底：每轮最多施肥一次，按「上限/批量步长 + 余量」估算并留足两场景的量
            final int MAX_SPREAD_ROUND = (MAIN_SPREAD_DAILY_LIMIT / BATCH_SPREAD_SIZE + 10) * 8;
            int round = 0;
            for (; round < MAX_SPREAD_ROUND; round++) {
                boolean hasSpread = false;
                boolean anySceneQualified = false;
                // 遍历可用场景进行施肥
                for (PlantScene scene : PlantScene.getEntries()) {
                    if (enableSceneList.contains(scene.name()) && spreadCfgSceneList.contains(scene.name()) && targetSpreadTimes() > 0) {
                        anySceneQualified = true;
                        // 切换场景。新版支付宝上该接口可能已下线（400000040），
                        // 若账号当前本就停在该场景，不切也能施肥；继续走后面的查询，
                        // 场景不对时 canSpreadManure 会自行返回 false，不会误施肥。
                        if (!switchPlantScene(scene)) {
                            Log.i(TAG, "农场施肥⏭️切换场景失败[" + scene.name() + "]，先按当前场景尝试");
                        }
                        // 检查是否可施肥
                        if (!canSpreadManure(scene)) {
                            continue;
                        }
                        // 执行施肥
                        if (doSpreadManure(scene)) {
                            hasSpread = true;
                            break;
                        }
                    }
                }

                // 场景没对上（服务端未下发该场景/配置里没勾）时静默跳过，留一行便于定位
                if (!anySceneQualified) {
                    Log.record("农场施肥⏭️场景未启用#可用" + enableSceneList + "#配置" + spreadCfgSceneList);
                }

                // 查询施肥活动奖励
                querySpreadManureActivity();

                // 等待间隔时间（最小间隔：空闲已超过则免等待，只快不慢；读 run() 快照避免跨账号串配置）
                TaskRateLimiter.await("AntOrchard.spreadManure", spreadCfgInterval);

                if (!hasSpread) {
                    break;
                }
            }
            if (round >= MAX_SPREAD_ROUND) {
                Log.record("农场施肥⏭️已达单轮循环上限[" + MAX_SPREAD_ROUND + "]，本轮停止");
            }
            // 检测点D：轮末
            tryChangeSeed("轮末");
        } catch (Throwable t) {
            Log.err(TAG, "orchardSpreadManure err:", t);
        }
    }

    /**
     * 切号后重置施肥统计：static 计数器是进程级的，账号1 施满 200 次后切到账号2，
     * spreadUsedTimes 仍是 200，doSpreadManure 直接判「已达上限」不再施肥——
     * 账号2 明明还有额度却一粒肥都不施，农场模块还会卡死在施肥循环里反复空转。
     * 手动登录账号 = 进程重启，static 清零，所以手动登录后施肥正常。
     */
    private static String lastSpreadUid = "";

    /**
     * 施肥配置快照：ConfigV2.load 是同步反序列化进单例，跨账号加载会把共享的模块字段
     * 整体替换成别的账号的值。账号1 模块运行中途账号3 加载配置后，施肥开关/次数上限
     * 读到的是账号3 的值——施肥被静默跳过且无日志。run() 开头快照一次，施肥段只读快照。
     */
    private static boolean spreadCfgEnabled;
    private static int spreadCfgCountLimit;
    private static boolean spreadCfgUseBatch;
    private static int spreadCfgInterval = 500;
    private static final Set<String> spreadCfgSceneList = new LinkedHashSet<>();

    private void snapshotSpreadConfig() {
        spreadCfgEnabled = Boolean.TRUE.equals(orchardSpreadManure.getValue());
        Integer countLimit = orchardSpreadManureCount.getValue();
        spreadCfgCountLimit = countLimit == null ? 0 : countLimit;
        spreadCfgUseBatch = Boolean.TRUE.equals(useBatchSpread.getValue());
        Integer interval = executeInterval.getValue();
        spreadCfgInterval = interval == null ? 500 : interval;
        Set<String> scenes = orchardSpreadManureSceneList.getValue();
        spreadCfgSceneList.clear();
        if (scenes != null) {
            spreadCfgSceneList.addAll(scenes);
        }
    }

    private static void resetSpreadStatIfAccountChanged(String uid) {
        if (uid.equals(lastSpreadUid)) {
            return;
        }
        if (!lastSpreadUid.isEmpty()) {
            Log.record("农场施肥🔁切换账号，重置施肥统计");
        }
        lastSpreadUid = uid;
        spreadStatDate = "";
        fertilizerProgress = 0;
        spreadUsedTimes = 0;
        spreadUseBatchThisTime = false;
        spreadLimitLoggedThisRun = false;
        spreadShortageLoggedThisRun = false;
        spreadHappyPoint = -1;
        spreadWateringCost = -1;
        enableSceneList.clear();
    }

    /**
     * 施肥统计跨天重置：进程常驻跨 0 点时 static 计数不会自动清零，
     * 不重置会把昨天的施肥次数当成今天的，日志「当前[xx次]」会越滚越大。
     */
    private static void resetSpreadStatIfNewDay() {
        String today = TimeUtil.getDateStr();
        if (today.equals(spreadStatDate)) {
            return;
        }
        if (!spreadStatDate.isEmpty()) {
            Log.record("农场施肥🌱已跨天，重置施肥次数统计[" + spreadStatDate + "→" + today + "]");
        }
        spreadStatDate = today;
        fertilizerProgress = 0;
        spreadUsedTimes = 0;
        spreadLimitLoggedThisRun = false;
        spreadShortageLoggedThisRun = false;
        spreadHappyPoint = -1;
        spreadWateringCost = -1;
    }

    /**
     * 执行施肥操作
     */
    private boolean doSpreadManure(PlantScene scene) {
        try {
            String sceneName = scene.name();
            boolean seedChangedBeforeSpread = false;
            if (scene == PlantScene.main) {
                // 队员让路：进度已到30%就停，把次数留给队长换种
                if (memberShouldWait()) {
                    if (!Status.hasFlagToday("orchard::memberWaitLogged")) {
                        Log.record("农场施肥⏭️队员进度已到"
                                + String.format("%.2f", OrchardChangeSeed.percentOf(curSeedTotalValue, curSeedPercent))
                                + "%[等级" + curSeedLevel + "], 等队长换种");
                        Status.flagToday("orchard::memberWaitLogged", userId);
                    }
                    return false;
                }
                // 检测点B：浇前（换种成功会把进度清零，直接对新种子施肥）
                seedChangedBeforeSpread = tryChangeSeed("浇前");
            }
            String wua = getWua();
            String result = AntOrchardRpcCall.orchardSpreadManure(sceneName, spreadUseBatchThisTime, wua);
            JSONObject jo = new JSONObject(result);

            // 场景侧的业务拒绝（P03 场景未就绪 / P14 摇钱树已达持仓金额上限）再请求也不会变，
            // 打当日标记后当天不再重放批量请求，也避免被当成 error 打印
            String resultCode = jo.optString("resultCode", "");
            if ("P03".equals(resultCode) || "P14".equals(resultCode)) {
                Status.flagToday("spreadManureLimit:" + sceneName, userId);
                Log.record("农场施肥⏭️[" + sceneName + "]被拒：" + jo.optString("memo", resultCode));
                return false;
            }

            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return false;
            }

            JSONObject taobaoData = new JSONObject(jo.getString("taobaoData"));
            int cost = taobaoData.getInt("currentCost");
            boolean batch = spreadUseBatchThisTime;
            // 当前次数 = 施肥前服务端已计 + 本次实际生效量（一键5次按 5 计）
            Log.farm("芭芭农场🌳" + scene.nickname() + "施肥#消耗[" + cost + "g肥料]"
                    + (batch ? "#一键5次" : "") + "#目标[" + targetSpreadTimes() + "次]"
                    + "#当前[" + (spreadUsedTimes + (batch ? BATCH_SPREAD_SIZE : 1)) + "次]");

            // 检查施肥进度：服务端受理了请求但进度完全没动（delta == 0）才是风控信号，
            // 继续施只会白耗肥料，故当日停。
            // 单次施肥正常加 1 点、一键5次正常加 5 点，这些都是正常推进，不能当风控拦截。
            if (taobaoData.has("currentStage")) {
                JSONObject stage = taobaoData.getJSONObject("currentStage");
                int newProgress = stage.optInt("totalValue", fertilizerProgress);
                int delta = newProgress - fertilizerProgress;
                // delta 为负＝跨场景或基线过期，不作判据（判了会把没被限制的场景也停掉）
                if (delta == 0) {
                    Log.record("施肥" + (batch ? "一键5次" : "单次") + "进度未变化，今日停止施肥！#场景[" + sceneName + "]#施肥前进度[" + fertilizerProgress + "]#施肥后进度[" + newProgress + "]#已施肥次数[" + spreadUsedTimes + "/" + targetSpreadTimes() + "]");
                    Status.flagToday("spreadManureLimit:" + sceneName, userId);
                }
                fertilizerProgress = newProgress;
                if (scene == PlantScene.main) {
                    // 刷新换种判定用的实时进度/等级/档位
                    curSeedTotalValue = newProgress;
                    double curLevelProgress = stage.optDouble("currentLevelProgressPercentage", curSeedPercent);
                    if (curLevelProgress > 0) {
                        curSeedPercent = curLevelProgress;
                    }
                    int stageLevel = stage.optInt("stageLevel", -1);
                    if (stageLevel > 0) {
                        curSeedLevel = stageLevel;
                    }
                    String stagePriceValue = stage.optString("priceValue", stage.optString("seedValue", ""));
                    if (!stagePriceValue.isEmpty()) {
                        curSeedValue = stagePriceValue;
                    }
                    try {
                        String stagePv = stage.optString("virtualValue", stage.optString("promotionPriceYuan", ""));
                        if (!stagePv.isEmpty()) {
                            curSeedPrice = Double.parseDouble(stagePv.trim());
                        }
                    } catch (Throwable ignored) {
                    }
                    // 检测点C：浇后立即判，命中即换
                    tryChangeSeed("浇后");
                }
            }
            return true;
        } catch (Throwable t) {
            Log.err(TAG, "doSpreadManure err:", t);
            return false;
        }
    }


    public String getWua() {
        if (wuaList == null) {
            try {
                String content = FileUtil.readFromFile(FileUtil.getWuaFile());
                if (content != null && !content.trim().isEmpty()) {
                    wuaList = content.split("\n");
                } else {
                    wuaList = new String[0];
                }
            } catch (Throwable ignored) {
                wuaList = new String[0];
            }
        }
        if (wuaList.length > 0) {
            // 修复：修正数组索引边界
            int index = RandomUtil.nextInt(0, wuaList.length);
            return wuaList[index];
        }
        return ""; // 返回空字符串而不是null
    }

    /** 服务端每日施肥次数名义上限（单次计，`wateringLeftTimes` 是剩余次数） */
    private static final int MAIN_SPREAD_DAILY_LIMIT = 200;

    /** 一键施肥一次顶 5 次（服务端按单次累加已施肥次数） */
    private static final int BATCH_SPREAD_SIZE = 5;

    /**
     * 利用边界漏洞可达的实际日上限：已施肥达 {@code MAIN_SPREAD_DAILY_LIMIT - 1}（199）次后，
     * 再用一次「一键5次」批量，服务端允许该批量 5 次全部生效，总次数 = 199 + 5 = 204。
     * 主场景与余额宝(yeb)场景通用。
     */
    private static final int MAIN_SPREAD_BURST_LIMIT = MAIN_SPREAD_DAILY_LIMIT - 1 + BATCH_SPREAD_SIZE; // 199 + 5 = 204

    /**
     * 「每日次数」折算成主场景施肥目标：
     * 1-200 = 填多少施多少（普通）；204 = 边界突破 204（199+一键5次）；
     * 219 = 先到 199，再用道具突破到 219，道具失败自动降级 204。
     */
    private int targetSpreadTimes() {
        int times = configuredSpreadCount();
        if (times == BREAKTHROUGH_219_TARGET) {
            if (Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE)) {
                return BREAKTHROUGH_219_TARGET;
            }
            if (Status.hasFlagToday(FLAG_219_FAILED_TODAY)) {
                return BREAKTHROUGH_204_TARGET;
            }
            return MAIN_SPREAD_DAILY_LIMIT - 1;
        }
        if (times == BREAKTHROUGH_204_TARGET) {
            return BREAKTHROUGH_204_TARGET;
        }
        return Math.min(times, MAIN_SPREAD_DAILY_LIMIT);
    }

    /**
     * 本次是否走一键5次：剩余次数恰为 5 的整数倍时才发批量，
     * 余数先由单次补足，因此总数精确落在目标上且不会越过。
     */
    private static boolean shouldBatchSpread(int target, int usedTimes) {
        int remain = target - usedTimes;
        return remain > 0 && remain % BATCH_SPREAD_SIZE == 0;
    }

    /** 肥料不足只播报一次：两个场景同池，另一个场景不再重复同一事实 */
    private static void logSpreadShortage(int happyPoint, int needCost) {
        if (spreadShortageLoggedThisRun) {
            return;
        }
        spreadShortageLoggedThisRun = true;
        Log.record("农场施肥⏭️肥料不足[" + happyPoint + "/" + needCost + "g]");
    }

    /**
     * 检查是否可以施肥
     */
    private boolean canSpreadManure(PlantScene scene) {
        // 检查是否达到今日限制
        if (Status.hasFlagToday("spreadManureLimit:" + scene.name())) {
            Log.record("农场施肥⏭️[" + scene.name() + "]今日已被风控标记，跳过");
            return false;
        }

        if (scene == PlantScene.main) {
            if (configuredSpreadCount() <= 0) {
                return false;
            }
        } else if (normalSpreadLimit() <= 0) {
            return false;
        }

        try {
            switch (scene) {
                case main:
                    // 主场景施肥检查
                    JSONObject mainAccount = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
                    if (!MessageUtil.checkResultCode(TAG, mainAccount)) {
                        return false;
                    }
                    JSONObject accountInfo = mainAccount.optJSONObject("farmMainAccountInfo");
                    if (accountInfo == null) {
                        // 未开通/未绑定农场时不会返回该字段，跳过施肥即可
                        return false;
                    }
                    int happyPoint = Integer.parseInt(accountInfo.getString("happyPoint"));
                    int wateringCost = accountInfo.getInt("wateringCost");
                    spreadHappyPoint = happyPoint;
                    spreadWateringCost = wateringCost;
                    int leftTimes = accountInfo.getInt("wateringLeftTimes");
                    int usedTimes = MAIN_SPREAD_DAILY_LIMIT - leftTimes;
                    // 主场景的已施肥次数同样要写进统计字段，否则日志「当前[xx次]」一直是旧值
                    spreadUsedTimes = usedTimes;

                    int configured = configuredSpreadCount();
                    boolean mode219 = configured == BREAKTHROUGH_219_TARGET;
                    boolean mode204 = configured == BREAKTHROUGH_204_TARGET;
                    boolean done219 = Status.hasFlagToday(FLAG_BREAKTHROUGH_219_DONE);
                    boolean failed219 = Status.hasFlagToday(FLAG_219_FAILED_TODAY);

                    // 219模式：今日已完成 → 直接收工，避免重复兑换
                    if (mode219 && done219) {
                        if (!spreadLimitLoggedThisRun) {
                            spreadLimitLoggedThisRun = true;
                            Log.record("农场施肥⏭️已达次数上限[219/219]");
                        }
                        return false;
                    }
                    // 219模式：道具唯一可用时机是剩余恰好1次（已施199）时
                    if (mode219 && !failed219 && leftTimes == 1 && !breakthrough219TriedThisRun) {
                        breakthrough219TriedThisRun = true;
                        int progressBefore = getFertilizerProgress();
                        int itemCount = OrchardBreakthrough.breakthrough219();
                        if (itemCount > 0) {
                            int counted = itemCount >= 2 ? Math.min(itemCount, ITEM_WATERING_TIMES) : ITEM_WATERING_TIMES;
                            int mainBase = Math.min(usedTimes, MAIN_SPREAD_DAILY_LIMIT - 1);
                            int total = mainBase + counted;
                            int deltaPoint = progressBefore > 0 ? getFertilizerProgress() - progressBefore : -1;
                            String progressTag = deltaPoint < 0 ? ""
                                    : deltaPoint > 0 ? "[进度+" + String.format("%.2f%%", deltaPoint / 100.0d) + "]" : "[进度未涨]";
                            Status.flagToday(FLAG_BREAKTHROUGH_219_DONE, userId);
                            Log.farm("芭芭农场🎯突破[施" + total + "次][主施" + mainBase
                                    + "][道具" + counted + "]"
                                    + (total >= BREAKTHROUGH_219_TARGET ? "[今日到顶]" : "[未达219]") + progressTag);
                            return false;
                        }
                        Status.flagToday(FLAG_219_FAILED_TODAY, userId);
                        failed219 = true;
                        Log.farm("芭芭农场🎯突破[道具未消耗][219未成][改走204]");
                    }

                    int target;
                    boolean forceBatch = false;
                    if (mode219) {
                        if (failed219) {
                            target = BREAKTHROUGH_204_TARGET;
                            forceBatch = true;
                        } else {
                            // 先推进到199，下一次循环 leftTimes==1 触发道具
                            target = MAIN_SPREAD_DAILY_LIMIT - 1;
                        }
                    } else if (mode204) {
                        target = BREAKTHROUGH_204_TARGET;
                        forceBatch = true;
                    } else {
                        target = Math.min(configured, MAIN_SPREAD_DAILY_LIMIT);
                    }

                    // 剩余次数为 5 的整数倍时才批量，余数先单次补足；204/219 降级那一步强制批量
                    boolean batch = (forceBatch || Boolean.TRUE.equals(useBatchSpread.getValue()))
                            && shouldBatchSpread(target, usedTimes);
                    // 一键5次时服务端一次要消耗 5 倍肥料，余额判据必须按批量算，否则会发出注定失败的请求
                    int needCost = batch ? wateringCost * BATCH_SPREAD_SIZE : wateringCost;
                    if (happyPoint < needCost) {
                        if (batch) {
                            // 肥料不足 5 倍：退回单次（若还能施单次）
                            batch = false;
                            needCost = wateringCost;
                            if (happyPoint < needCost) {
                                logSpreadShortage(happyPoint, needCost);
                                return false;
                            }
                        } else {
                            logSpreadShortage(happyPoint, needCost);
                            return false;
                        }
                    }
                    if (usedTimes >= target || (usedTimes >= MAIN_SPREAD_DAILY_LIMIT && leftTimes <= 0)) {
                        if (!spreadLimitLoggedThisRun) {
                            spreadLimitLoggedThisRun = true;
                            Log.record("农场施肥⏭️已达次数上限[" + usedTimes + "/" + target + "]");
                        }
                        return false;
                    }
                    spreadUseBatchThisTime = batch;
                    return true;

                case yeb:
                    // 余额宝场景施肥检查
                    JSONObject yebProgress = new JSONObject(AntOrchardRpcCall.orchardIndex());
                    if (!MessageUtil.checkResultCode(TAG, yebProgress) || !yebProgress.has("yebScenePlantInfo")) {
                        return false;
                    }
                    JSONObject progressInfo = yebProgress.getJSONObject("yebScenePlantInfo").getJSONObject("plantProgressInfo");
                    int currentProgress = progressInfo.getInt("spreadProgress");
                    int yebLimit = normalSpreadLimit();

                    // 与主场景同一套对齐规则；余额宝同样适用 199+5 漏洞
                    boolean batchY = Boolean.TRUE.equals(useBatchSpread.getValue())
                            && shouldBatchSpread(yebLimit, currentProgress);
                    // 只有批量需要 5 倍余额，才额外查一次主账号；单次直接用 main 场景已缓存的余额
                    if (batchY) {
                        JSONObject yebMain = new JSONObject(AntOrchardRpcCall.orchardSyncIndex());
                        if (!MessageUtil.checkResultCode(TAG, yebMain)) {
                            // 同步校验失败拿不到余额：保守退回单次，避免发出注定失败的 5 倍批量
                            batchY = false;
                        } else {
                            JSONObject yai = yebMain.optJSONObject("farmMainAccountInfo");
                            if (yai == null) {
                                // 未开通农场时无该字段：保守退回单次
                                batchY = false;
                            } else {
                                spreadHappyPoint = Integer.parseInt(yai.getString("happyPoint"));
                                spreadWateringCost = yai.getInt("wateringCost");
                                if (spreadHappyPoint < spreadWateringCost * BATCH_SPREAD_SIZE) {
                                    // 肥料不足 5 倍：退回单次
                                    batchY = false;
                                }
                            }
                        }
                    }
                    // 肥料与主账号同池：单次也用同一余额判据，否则会发出注定被拒的请求（余额未知时不拦）
                    if (spreadHappyPoint >= 0 && spreadWateringCost >= 0) {
                        int needCostY = batchY ? spreadWateringCost * BATCH_SPREAD_SIZE : spreadWateringCost;
                        if (spreadHappyPoint < needCostY) {
                            logSpreadShortage(spreadHappyPoint, needCostY);
                            return false;
                        }
                    }
                    // 修正原 `limit < dailyLimit`：允许推进到漏洞上限 204（dailyLimit 名义 200），避免 yeb 完全不施肥
                    if (currentProgress >= yebLimit) {
                        return false;
                    }
                    spreadUseBatchThisTime = batchY;
                    return true;

                default:
                    return false;
            }
        } catch (Throwable t) {
            Log.err(TAG, "canSpreadManure err:", t);
            return false;
        }
    }

    /**
     * 切换种植场景
     */
    private boolean switchPlantScene(PlantScene scene) {
        try {
            String sceneName = scene.name();
            String result = AntOrchardRpcCall.switchPlantScene(sceneName);
            return MessageUtil.checkResultCode(TAG, new JSONObject(result));
        } catch (Throwable t) {
            Log.err(TAG, "switchPlantScene err:", t);
            return false;
        }
    }

    /**
     * 查询施肥活动奖励
     */
    private void querySpreadManureActivity() {
        try {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardIndex());
            if (MessageUtil.checkResultCode(TAG, jo) && jo.has("spreadManureActivity")) {
                JSONObject activity = jo.getJSONObject("spreadManureActivity");
                JSONObject stage = activity.getJSONObject("spreadManureStage");
                if ("FINISHED".equals(stage.getString("status"))) {
                    String sceneCode = stage.getString("sceneCode");
                    String taskType = stage.getString("taskType");
                    String result = AntOrchardRpcCall.receiveTaskAward(sceneCode, taskType);
                    JSONObject awardJo = new JSONObject(result);
                    if (MessageUtil.checkResultCode(TAG, awardJo)) {
                        int awardCount = awardJo.getInt("incAwardCount");
                        Log.farm("芭芭农场🎁丰收礼包#获得[" + awardCount + "g肥料]");
                        FarmFertilizerStats.add(awardCount);
                    } else {
                        // 领奖收口：先按列表复核"已领到"，未确认才交自动拉黑
                        TaskAward.confirmReceivedOrBlackList("芭芭农场🎁丰收礼包",
                                k -> probeSpreadManureStageStatus(), taskType, "丰收礼包",
                                () -> MessageUtil.checkResultCodeAndMarkTaskBlackList(
                                        "AntOrchardTaskList", "丰收礼包", awardJo),
                                msg -> Log.farm(msg));
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "querySpreadManureActivity err:", t);
        }
    }

    /**
     * 农场任务列表处理
     */
    private void orchardListTask() {
        try {
            String result = AntOrchardRpcCall.orchardListTask();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }

            boolean inTeam = jo.optBoolean("inTeam", false);
            Log.record(inTeam ? "当前为芭芭农场 team 模式（合种/帮帮种已开启）" : "当前为普通单人农场模式");

            // 处理签到任务
            if (jo.has("signTaskInfo")) {
                handleSignTask(jo.getJSONObject("signTaskInfo"));
            }

            // 处理任务列表
            JSONArray taskArray = jo.getJSONArray("taskList");
            handleTaskList(taskArray);

            // 触发已完成任务的奖励
            triggerTbTask();
        } catch (Throwable t) {
            Log.err(TAG, "orchardListTask err:", t);
        }
    }

    /**
     * 处理签到任务
     */
    private void handleSignTask(JSONObject signInfo) {
        if (Status.hasFlagToday("orchardSign")) {
            return;
        }

        try {
            JSONObject currentSign = signInfo.getJSONObject("currentSignItem");
            if (currentSign.getBoolean("signed")) {
                Log.record("农场今日已签到");
                Status.flagToday("orchardSign", userId);
                return;
            }

            // 执行签到
            String result = AntOrchardRpcCall.orchardSign();
            JSONObject signJo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, signJo)) {
                JSONObject newSignInfo = signJo.getJSONObject("signTaskInfo").getJSONObject("currentSignItem");
                int continuousDays = newSignInfo.getInt("currentContinuousCount");
                int award = newSignInfo.getInt("awardCount");
                Log.farm("农场任务📅七天签到[第" + continuousDays + "天]#获得[" + award + "g肥料]");
                FarmFertilizerStats.add(award);
                Status.flagToday("orchardSign", userId);
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleSignTask err:", t);
        }
    }

    /**
     * 处理任务列表
     */
    private void handleTaskList(JSONArray taskArray) {
        try {
            for (int i = 0; i < taskArray.length(); i++) {
                JSONObject jo = taskArray.getJSONObject(i);
                String taskStatus = jo.getString("taskStatus");
                if (TaskStatus.RECEIVED.name().equals(taskStatus)) {
                    continue;
                }

                // 跳过黑名单任务
                String groupId = jo.optString("groupId", "");
                JSONObject displayConfig = jo.optJSONObject("taskDisplayConfig");
                String title = displayConfig != null ? displayConfig.optString("title", "未知任务") : "未知任务";
                String desc = displayConfig == null ? "" : displayConfig.optString("desc");
                String targetUrl = displayConfig == null ? ""
                        : TaskAlternative.firstNonEmpty(displayConfig.optString("targetUrl"),
                        displayConfig.optString("taskJumpUrl"), displayConfig.optString("link"));
                if (AntOrchardTaskList.getValue().contains(title)) {
                    //第2步：黑名单任务跳过（游戏/跳转第三方任务由 TaskAlternative 执行一次后跳过）
                    TaskAlternative.handleGameTask(new io.github.daqinshihuang.sesame.model.task.antGame.TaskAlternative.GameTask(
                            "AntOrchardTaskList", title, desc, targetUrl, taskStatus)
                            .bizKey(jo.optString("taskId"))
                            .rights(jo.optInt("rightsTimes", 0), jo.optInt("rightsTimesLimit", 0))
                            .taskRemain(jo.optInt("taskRemain", 0))
                            .taskPlayType(TaskAlternative.firstNonEmpty(jo.optString("taskPlayType"),
                                    jo.optString("taskProdPlayType")))
                            .taskMode(jo.optString("taskMode"))
                            .taskSceneCode(jo.optString("sceneCode"))
                            .scene("ORCHARD", "H5")
                            .version(TaskAlternative.DEFAULT_VERSION));
                    continue;
                }

                if (TaskStatus.TODO.name().equals(taskStatus)) {
                    // 底线：交易/支付类任务一律不申报、一次即**永久**拉黑。
                    // taskId 与 groupId 都查（服务端两处键名不统一：ORCHARD_NORMAL_CHONGZHI9 /
                    // ORCHARD_NCLY_CHARGE1_XDDQ 这类"充值"任务正是靠这两个键识别的）。
                    if (TaskAlternative.isTransactionTask(jo.optString("taskId"))
                            || TaskAlternative.isTransactionTask(groupId)) {
                        MessageUtil.MarkTaskBlackListPermanent("AntOrchard", "AntOrchardTaskList",
                                "农场肥料任务", title);
                        Log.farm("肥料任务⏭️交易/履约类[" + title + "]#不申报，已永久拉黑");
                        continue;
                    }
                    // 本日已按列表核对通过：不再重复上报（省一轮全量重做）。
                    // 但**多次任务**（rightsTimes < rightsTimesLimit）还有剩余次数时不能跳过——
                    // 否则当天只做成第一次就卡住，永远推不满。
                    int rightsTimes = jo.optInt("rightsTimes", 0);
                    int rightsTimesLimit = jo.optInt("rightsTimesLimit", 0);
                    boolean exhausted = rightsTimesLimit > 0 && rightsTimes >= rightsTimesLimit;
                    if (exhausted && TaskAlternative.verifiedToday(jo.optString("taskId"))) {
                        continue;
                    }
                    if (!finishOrchardTask(jo)) {
                        continue;
                    }
                    TimeUtil.sleep(500);
                }

                // 处理已完成的任务奖励（已在triggerTbTask中统一处理）
            }
            // 本日已完成的不再重复上报：静默（每轮恒定的状态，模块汇总行已交代本轮跑过）。
            // 首轮做成时的「肥料任务🧾完成[…]第N次」由 finishTaskTwice 打，那才是结果，照常保留。
            // 核对本轮 doFarmTask 的结果（响应不可信，以任务列表为准）
            verifyPendingTasksByList();
        } catch (Throwable t) {
            Log.err(TAG, "handleTaskList err:", t);
        }
    }

    /**
     * 完成农场任务
     */
    private boolean finishOrchardTask(JSONObject task) {
        try {
            if (!task.has("taskDisplayConfig")) {
                return false;
            }
            if (!task.getJSONObject("taskDisplayConfig").has("title")) {
                return false;
            }
            String title = task.getJSONObject("taskDisplayConfig").getString("title");
            String actionType = task.getString("actionType");
            String sceneCode = task.optString("sceneCode");
            String taskId = task.optString("taskId");

            // 处理广告任务（VISIT、XLIGHT类型）
            if ("VISIT".equals(actionType) || "XLIGHT".equals(actionType)) {
                int rightsTimes = task.optInt("rightsTimes", 0);
                int rightsTimesLimit = task.optInt("rightsTimesLimit", 0);

                // 从extend字段获取限制次数
                JSONObject extend = task.optJSONObject("extend");
                if (extend != null && rightsTimesLimit <= 0) {
                    String limitStr = extend.optString("rightsTimesLimit", "");
                    if (!limitStr.isEmpty()) {
                        try {
                            rightsTimesLimit = Integer.parseInt(limitStr);
                        } catch (Exception ignored) {
                            // 坏值等于没给：这条任务会被当单档跑，必须留痕
                            Log.i(TAG, "rightsTimesLimit 非法，按单档处理: " + limitStr);
                        }
                    }
                }

                int timesToDo = (rightsTimesLimit > 0) ? (rightsTimesLimit - rightsTimes) : 1;
                if (timesToDo <= 0) {
                    return true;
                }

                for (int cnt = 0; cnt < timesToDo; cnt++) {
                    // taskId 当作 taskType 传给 finishTask（该 RPC 的参数名就叫 taskType）
                    String via = finishTaskTwice(sceneCode, title, taskId);
                    if (via != null) {
                        // 响应成功 ≠ 服务端已推进：部分任务回成功但任务仍 0/N（如"逛一逛快手/逛一逛淘宝拍照"）
                        // 故不再按响应打「完成」，交 verifyPendingTasksByList 用任务列表定论
                        // （做成→打当日标记；没做成→交自动拉黑），避免假完成与每轮重刷。
                        Log.farm("肥料任务🕓已触发[" + title + "]第" + (rightsTimes + cnt + 1) + "次#" + via
                                + "，结果以任务列表为准");
                        pendingVerifyTasks.put(taskId, title);
                    } else {
                        break;
                    }
                    TimeUtil.sleep(500);
                }
                return true;
            }

            // 处理触发型任务
            if ("TRIGGER".equals(actionType) || "ADD_HOME".equals(actionType) || "PUSH_SUBSCRIBE".equals(actionType)) {
                // taskId 当作 taskType 传递。同 VISIT：响应成功 ≠ 服务端已推进
                // （"试玩农场爆款游戏"回成功但任务仍 0/1），故不按响应打「完成」，
                // 交 verifyPendingTasksByList 用任务列表定论。
                String via = finishTaskTwice(sceneCode, title, taskId);
                if (via != null) {
                    Log.farm("肥料任务🕓已触发[" + title + "]#" + via + "，结果以任务列表为准");
                    pendingVerifyTasks.put(taskId, title);
                }
                return true;
            }

            // 兜底：actionType 未知（SYSTEM_SWITCH / ANTFARM_COLLECT_MANURE / ANTFOREST_DEFOLIATION /
            // JUMP / P2P_NEW / GAME_CENTER 等）。这类任务多为"外跳打开淘宝/Tmall 页"或需真人操作，
            // finishTask/doFarmTask 的**响应会撒谎**——回成功但任务仍 0/N（如"去淘宝农场得肥料"
            // 需真打开淘宝页，Alipay 侧根本没有完成 RPC）。
            // 故不再按响应打「完成」：触发后统一交 verifyPendingTasksByList 用任务列表定论
            // （做成→打当日标记；没做成→交自动拉黑），并打当日标记避免同一天每轮重发、刷屏。
            // 多阶段任务（如玩一玩小游戏，访问即得、最多 3500 肥）按 rightsTimesLimit - rightsTimes 循环推满；
            // 单阶段任务循环 1 次，行为不变。上限 100：当 rightsTimesLimit 以肥料额编码时避免循环爆量。
            if (Status.hasFlagToday("orchard::fallback::" + taskId)) {
                return true;
            }
            Status.flagToday("orchard::fallback::" + taskId);
            int fbRights = task.optInt("rightsTimes", 0);
            int fbLimit = task.optInt("rightsTimesLimit", 0);
            JSONObject fbExtend = task.optJSONObject("extend");
            if (fbExtend != null && fbLimit <= 0) {
                String fbLimitStr = fbExtend.optString("rightsTimesLimit", "");
                if (!fbLimitStr.isEmpty()) {
                    try {
                        fbLimit = Integer.parseInt(fbLimitStr);
                    } catch (Exception ignored) {
                        Log.i(TAG, "rightsTimesLimit 非法，按单档处理: " + fbLimitStr);
                    }
                }
            }
            int fbTimes = (fbLimit > 0) ? Math.min(100, Math.max(1, fbLimit - fbRights)) : 1;
            for (int cnt = 0; cnt < fbTimes; cnt++) {
                String via = finishTaskTwice(sceneCode, title, taskId);
                if (via != null) {
                    Log.farm("肥料任务🕓已触发[" + title + "]第" + (fbRights + cnt + 1) + "次#" + via + "，结果以任务列表为准");
                    pendingVerifyTasks.put(taskId, title);
                } else {
                    break;
                }
                TimeUtil.sleep(500);
            }
            return true;
        } catch (Throwable t) {
            Log.err(TAG, "finishOrchardTask err:", t);
            return false;
        }
    }

    /**
     * `doFarmTask` 已发出、但响应不足以判定成败的任务：{@code taskId -> 标题}。
     * <p>由 {@link #verifyPendingTasksByList()} 在列表处理完后用任务列表状态核对。
     */
    private static final LinkedHashMap<String, String> pendingVerifyTasks = new LinkedHashMap<>();

    /** 同轮核对配置（见 TaskAlternative.verify） */
    private static final TaskAlternative.VerifyConfig VERIFY_CFG = new TaskAlternative.VerifyConfig(
            "AntOrchard", "AntOrchardTaskList", "农场肥料任务", "肥料任务", true, msg -> Log.farm(msg));

    /**
     * 完成任务（两条腿）：先 {@code finishTask}，不成功再用 {@code taskId} 当 bizKey 走 doFarmTask
     * （响应不可信，见 {@link TaskAlternative}）。
     *
     * @return 生效的接口名（finishTask / doFarmTask）；两条都失败或异常返回 null
     */
    private static String finishTaskTwice(String sceneCode, String taskTitle, String taskId) {
        try {
            JSONObject finishResponse = new JSONObject(AntOrchardRpcCall.finishTask(sceneCode, taskId));
            // 首选接口对多数任务必然回错（400000040 不支持调用、400000001 任务未配置），属预期：
            // 静默判定，交给 doFarmTask 与列表核对；其它错误仍照常记录
            String finishCode = finishResponse.optString("code", "").trim();
            boolean expectedFail = MessageUtil.isUnsupportedRpc(finishResponse) || "400000001".equals(finishCode);
            if (!expectedFail && MessageUtil.checkSuccess(TAG, finishResponse)) {
                // 首选直接成功：打当日标记，后续轮次不再重复上报（本轮连发在循环内照常进行）
                TaskAlternative.markVerifiedToday(taskId);
                return "finishTask";
            }
            JSONObject doFarmResponse = new JSONObject(AntOrchardRpcCall.doFarmTask(taskId, sceneCode));
            if (MessageUtil.checkSuccess(TAG, doFarmResponse)) {
                // 兜底直接成功：同样打当日标记
                TaskAlternative.markVerifiedToday(taskId);
                return "doFarmTask";
            }
            // 400000040 可能已被另一种实现方案做成，不拉黑、记 pending 交给列表核对；其它错误码=真做不了，照常拉黑
            if (!MessageUtil.isUnsupportedRpc(finishResponse)) {
                MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", taskTitle, finishResponse);
            } else {
                // doFarmTask 的响应对这类任务**不可信**：回 102「服务器正在开小差」但任务其实被做成了
                // （rightsTimes 0→1、状态转 RECEIVED）；也有同样回 102 而真没做成的。
                // 所以既不能据响应判失败（会把做成的任务拉黑），也不能判成功（真做不了的会每轮白试）：
                // 记下来，由 handleTaskList 在列表处理完后**按任务列表状态核对**
                pendingVerifyTasks.put(taskId, taskTitle);
            }
            Log.i("肥料任务🕓已触发[" + taskTitle + "]#首选=" + finishResponse.optString("code")
                    + "#兜底=" + TaskAlternative.describe(doFarmResponse) + "，结果以任务列表为准");
        } catch (Throwable t) {
            Log.err(TAG, "finishTaskTwice err:", t);
        }
        return null;
    }

    /**
     * 核对「已触发但响应不可信」的任务：等几秒后重拉任务列表，**仍未完成**的才计入自动拉黑。
     * <p>为什么以任务列表为准：见 {@link #finishTaskTwice} 的注释——响应会撒谎（回 102 但已做成），
     * 服务端是异步推进状态的，只有任务列表的 {@code taskStatus} 才是最终判据。
     */
    private static void verifyPendingTasksByList() {
        TaskAlternative.verify(pendingVerifyTasks, VERIFY_CFG, () -> {
            JSONObject jo = new JSONObject(AntOrchardRpcCall.orchardListTask());
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return null;
            }
            JSONArray taskArray = jo.optJSONArray("taskList");
            if (taskArray == null) {
                return null;
            }
            Set<String> stillTodo = new HashSet<>();
            for (int i = 0; i < taskArray.length(); i++) {
                JSONObject task = taskArray.optJSONObject(i);
                if (task == null || !TaskStatus.TODO.name().equals(task.optString("taskStatus"))) {
                    continue;
                }
                String taskId = task.optString("taskId", "");
                if (!taskId.isEmpty()) {
                    stillTodo.add(taskId);
                }
            }
            return stillTodo;
        });
    }

    /**
     * 触发淘宝任务奖励（领取所有已完成任务的奖励）
     */
    private void triggerTbTask() {
        try {
            String response = AntOrchardRpcCall.orchardListTask();
            JSONObject jo = new JSONObject(response);

            if (MessageUtil.checkResultCode(TAG, jo)) {
                JSONArray taskList = jo.optJSONArray("taskList");
                if (taskList == null) {
                    return;
                }
                for (int i = 0; i < taskList.length(); i++) {
                    JSONObject task = taskList.optJSONObject(i);
                    if (task == null) {
                        continue;
                    }
                    if (!"FINISHED".equals(task.optString("taskStatus", ""))) {
                        continue;
                    }

                    String title = task.getJSONObject("taskDisplayConfig").getString("title");
                    int awardCount = task.optInt("awardCount", 0);
                    String taskId = task.getString("taskId");
                    String taskPlantType = task.getString("taskPlantType");

                    // 跳过淘宝类型的任务（需要手动操作）
                    //if ("TAOBAO".equals(taskPlantType)) {
                    //    continue;
                    //}

                    String triggerResponse = AntOrchardRpcCall.triggerTbTask(taskId, taskPlantType);
                    JSONObject triggerJo = new JSONObject(triggerResponse);
                    //检查并标记黑名单任务
                    MessageUtil.checkResultCodeAndMarkTaskBlackList("AntOrchardTaskList", title, triggerJo);
                    if (MessageUtil.checkResultCode(TAG, triggerJo)) {
                        Log.farm("肥料领取🎖️任务[" + title + "]奖励#获得[" + awardCount + "g]");
                        FarmFertilizerStats.add(awardCount);
                        // 已领到：打当日标记，后续轮次不再逐个核对
                        Status.flagToday("orchard::tbAward::" + taskId, userId);
                    } else {
                        // 领奖收口：先按列表复核"已领到"，未确认才交自动拉黑
                        TaskAward.confirmReceivedOrBlackList("肥料领取🎖️",
                                k -> probeOrchardTaskAwardStatus(taskId), taskId, title, null,
                                msg -> Log.farm(msg));
                    }
                }
            } else {
                Log.record("获取任务列表失败: " + jo.getString("resultDesc"));
            }
        } catch (Throwable t) {
            Log.err(TAG, "triggerTbTask err:", t);
        }
    }

    /**
     * 领取七日礼包
     */
    private void drawLotteryPlus(JSONObject lotteryInfo) {
        if (Status.hasFlagToday("orchardLotteryPlus")) {
            return;
        }

        try {
            if (!lotteryInfo.has("userSevenDaysGiftsItem")) {
                return;
            }

            JSONObject giftItem = lotteryInfo.getJSONObject("userSevenDaysGiftsItem");
            JSONArray dailyGifts = giftItem.getJSONArray("userEverydayGiftItems");
            String itemId = lotteryInfo.getString("itemId");

            // 检查今日是否已领取
            for (int i = 0; i < dailyGifts.length(); i++) {
                JSONObject daily = dailyGifts.getJSONObject(i);
                if (daily.getString("itemId").equals(itemId) && daily.getBoolean("received")) {
                    Log.record("芭芭农场七日礼包当日奖励已领取");
                    Status.flagToday("orchardLotteryPlus", userId);
                    return;
                }
            }

            // 领取礼包
            String result = AntOrchardRpcCall.drawLottery();
            JSONObject drawJo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, drawJo)) {
                JSONObject lotteryPlusInfo = drawJo.optJSONObject("lotteryPlusInfo");
                JSONObject sevenDaysGiftsItem = lotteryPlusInfo == null
                        ? null : lotteryPlusInfo.optJSONObject("userSevenDaysGiftsItem");
                JSONArray awardArray = sevenDaysGiftsItem == null
                        ? null : sevenDaysGiftsItem.optJSONArray("userEverydayGiftItems");

                if (awardArray != null) {
                    for (int i = 0; i < awardArray.length(); i++) {
                        JSONObject award = awardArray.optJSONObject(i);
                        if (award == null) {
                            continue;
                        }
                        if (award.optString("itemId", "").equals(itemId)) {
                            int count = award.optInt("awardCount", 1);
                            Log.farm("芭芭农场🎁七日礼包#获得[" + count + "g肥料]");
                            FarmFertilizerStats.add(count);
                            Status.flagToday("orchardLotteryPlus", userId);
                            return;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "drawLotteryPlus err:", t);
        }
    }

    /**
     * 获取额外信息（每日肥料包）
     */
    private void extraInfoGet() {
        rabbitAmount = -1;
        rabbitMaxAmount = -1;
        if (Status.hasFlagToday("orchard::fertilizerPacket")) {
            // 肥料包已领，仍需读一次兔子快照
            try {
                JSONObject jo = new JSONObject(AntOrchardRpcCall.extraInfoGet());
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    extractRabbitSnapshot(jo);
                }
            } catch (Throwable ignored) {
            }
            return;
        }
        try {
            String result = AntOrchardRpcCall.extraInfoGet();
            JSONObject jo = new JSONObject(result);
            if (MessageUtil.checkResultCode(TAG, jo)) {
                extractRabbitSnapshot(jo);
                JSONObject data = jo.optJSONObject("data");
                JSONObject extraData = data == null ? null : data.optJSONObject("extraData");
                JSONObject fertilizerPacket = extraData == null ? null : extraData.optJSONObject("fertilizerPacket");
                if (fertilizerPacket == null) {
                    return;
                }
                String status = fertilizerPacket.optString("status", "");
                if ("todayFertilizerFinish".equals(status)) {
                    // 服务端回读：今日这个包已是「已领完」态（响应同时带 tomorrowFertilizerNum）→ 落当日标记
                    Status.flagToday("orchard::fertilizerPacket", userId);
                    return;
                }

                if ("todayFertilizerWaitTake".equals(status)) {
                    int fertilizerNum = fertilizerPacket.optInt("todayFertilizerNum", 0);
                    String takeResult = AntOrchardRpcCall.extraInfoSet();
                    if (MessageUtil.checkResultCode(TAG, new JSONObject(takeResult))) {
                        Log.farm("每日肥料💩[" + fertilizerNum + "g]");
                        FarmFertilizerStats.add(fertilizerNum);
                        // 回读确认服务端已离开「待领取」态才落当日标记；状态未知时宁可不打，下轮再查
                        JSONObject verify = new JSONObject(AntOrchardRpcCall.extraInfoGet());
                        if (MessageUtil.checkResultCode(TAG, verify)) {
                            JSONObject vData = verify.optJSONObject("data");
                            JSONObject vExtra = vData == null ? null : vData.optJSONObject("extraData");
                            JSONObject vPacket = vExtra == null ? null : vExtra.optJSONObject("fertilizerPacket");
                            if (vPacket == null || !"todayFertilizerWaitTake".equals(vPacket.optString("status", ""))) {
                                Status.flagToday("orchard::fertilizerPacket", userId);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "extraInfoGet err:", t);
        }
    }

    /** 从 extraInfoGet 回包解析兔子自产肥料快照 selfProduct（缺失时由淘宝 H5 通道补查） */
    private static void extractRabbitSnapshot(JSONObject jo) {
        try {
            JSONObject data = jo.optJSONObject("data");
            if (data == null) {
                return;
            }
            JSONObject self = data.optJSONObject("selfProduct");
            if (self == null) {
                JSONObject extra = data.optJSONObject("extraData");
                self = extra == null ? null : extra.optJSONObject("selfProduct");
            }
            if (self == null) {
                return;
            }
            try {
                rabbitAmount = Double.parseDouble(self.optString("amount", "-1"));
            } catch (Throwable ignored) {
                rabbitAmount = -1;
            }
            rabbitMaxAmount = self.optInt("maxAmount", -1);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 好友助力
     */
    private void orchardAssistFriend() {
        if (Status.hasFlagToday("orchardAssistLimit")) {
            return;
        }

        Set<String> friendList = assistFriendList.getValue();
        if (friendList == null || friendList.isEmpty()) {
            return;
        }

        try {
            for (String friendId : friendList) {
                if (Status.hasFlagToday("orchardAssist:" + friendId)) {
                    continue;
                }

                String result = AntOrchardRpcCall.achieveBeShareP2P(friendId);
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    Log.farm("芭芭农场🌳助力好友[" + UserIdMap.getShowName(friendId) + "]");
                } else if ("600000027".equals(jo.optString("code"))) {
                    Status.flagToday("orchardAssistLimit", userId);
                    return;
                }

                Status.flagToday("orchardAssist:" + friendId, userId);
                TimeUtil.sleep(5000);
            }
        } catch (Throwable t) {
            Log.err(TAG, "orchardAssistFriend err:", t);
        }
    }

    /**
     * 查询子场景活动（许愿、营地接管等）
     */
    private void querySubplotsActivity(String activityType) {
        try {
            String result = AntOrchardRpcCall.querySubplotsActivity(activityType);
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                return;
            }

            JSONArray activityList = jo.getJSONArray("subplotsActivityList");
            for (int i = 0; i < activityList.length(); i++) {
                JSONObject activity = activityList.getJSONObject(i);
                if (!activityType.equals(activity.getString("activityType"))) {
                    continue;
                }

                if ("WISH".equals(activityType)) {
                    handleWishActivity(activity);
                } else if ("CAMP_TAKEOVER".equals(activityType)) {
                    handleCampTakeoverActivity(activity);
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "querySubplotsActivity err:", t);
        }
    }

    /**
     * 处理许愿活动
     */
    private void handleWishActivity(JSONObject activity) {
        try {
            String activityId = activity.getString("activityId");
            String status = activity.getString("status");

            // 已完成则领取奖励
            if ("FINISHED".equals(status)) {
                String result = AntOrchardRpcCall.receiveOrchardRights(activityId, "WISH");
                JSONObject jo = new JSONObject(result);
                if (MessageUtil.checkResultCode(TAG, jo)) {
                    int amount = jo.getInt("amount");
                    Log.farm("农场许愿✨完成承诺#获得[" + amount + "g肥料]");
                    FarmFertilizerStats.add(amount);
                    querySubplotsActivity("WISH"); // 重新查询状态
                }
                return;
            }

            // 未开始则许下承诺
            if ("NOT_STARTED".equals(status)) {
                Integer mainCount = orchardSpreadManureCount.getValue();
                int targetCount = mainCount != null && mainCount >= 10 ? 10 : (mainCount != null && mainCount >= 3 ? 3 : 0);

                if (targetCount > 0) {
                    String extendStr = activity.optString("extend", "");
                    if (extendStr.isEmpty()) {
                        return;
                    }
                    JSONObject extend = new JSONObject(extendStr);
                    JSONArray options = extend.optJSONArray("wishActivityOptionList");
                    if (options == null) {
                        return;
                    }

                    for (int i = 0; i < options.length(); i++) {
                        JSONObject option = options.optJSONObject(i);
                        if (option == null) {
                            continue;
                        }
                        if (option.optInt("taskRequire", -1) == targetCount) {
                            String result = AntOrchardRpcCall.triggerSubplotsActivity(activityId, "WISH", option.getString("optionKey"));
                            if (MessageUtil.checkResultCode(TAG, new JSONObject(result))) {
                                Log.farm("农场许愿✨许下承诺[每日施肥" + targetCount + "次]");
                            }
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleWishActivity err:", t);
        }
    }

    /**
     * 处理营地接管活动
     */
    private void handleCampTakeoverActivity(JSONObject activity) {
        try {
            JSONObject extend = new JSONObject(activity.getString("extend"));
            JSONObject currentInfo = extend.getJSONObject("currentActivityInfo");
            String status = currentInfo.getString("activityStatus");

            // 待选择奖励
            if ("TO_CHOOSE_PRIZE".equals(status)) {
                JSONArray prizes = currentInfo.getJSONArray("recommendPrizeList");
                for (int i = 0; i < prizes.length(); i++) {
                    JSONObject prize = prizes.getJSONObject(i);
                    if ("FEILIAO".equals(prize.getString("prizeType"))) {
                        String result = AntOrchardRpcCall.choosePrize(prize.getString("sendOrderId"));
                        JSONObject jo = new JSONObject(result);
                        if (MessageUtil.checkResultCode(TAG, jo)) {
                            String prizeName = jo.getJSONObject("currentActivityInfo").getJSONObject("currentPrize").getString("prizeName");
                            Log.farm("速成奖励✨接受挑战#选择[" + prizeName + "]");
                        }
                        break;
                    }
                }
            }

            // 待完成任务
            if ("TO_DO_TASK".equals(status)) {
                JSONArray tasks = currentInfo.getJSONArray("taskList");
                handleTaskList(tasks);
                querySubplotsActivity("CAMP_TAKEOVER"); // 重新查询状态
            }
        } catch (Throwable t) {
            Log.err(TAG, "handleCampTakeoverActivity err:", t);
        }
    }

    /**
     * 查询余额宝收益
     */
    private void queryYebRevenueDetail() {
        try {
            String result = AntOrchardRpcCall.yebPlantSceneRevenuePage();
            JSONObject jo = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, jo)) {
                // 服务端常回 error 3000「系统出错，正在排查」⇒ 详情列表拿不到。
                // 但调用点的判据 yebSceneActivityInfo.revenueNotReceived=true 本身就是"有未领收益"的证据，
                // 故不再直接放弃，改为直接触发摇钱树（没收益时服务端会拒绝，不会误领）。
                Log.record("摇钱树收益详情未获取，改走直接触发：" + (result.length() > 200 ? result.substring(0, 200) : result));
                triggerYebMoneyTreeOnce();
                return;
            }

            JSONArray revenueList = jo.optJSONArray("yebRevenueDetailList");
            if (revenueList == null) {
                Log.record("摇钱树收益详情结构异常：" + (result.length() > 200 ? result.substring(0, 200) : result));
                triggerYebMoneyTreeOnce();
                return;
            }
            for (int i = 0; i < revenueList.length(); i++) {
                JSONObject revenue = revenueList.getJSONObject(i);
                if ("I".equals(revenue.optString("orderStatus"))) {
                    triggerYebMoneyTreeOnce();
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "queryYebRevenueDetail err:", t);
        }
    }

    /**
     * 触发摇钱树领奖：无论成败都留痕（原实现失败时静默，导致"到底是没收益还是接口不通"无法判断）。
     */
    private void triggerYebMoneyTreeOnce() {
        try {
            String triggerResult = AntOrchardRpcCall.triggerYebMoneyTree();
            JSONObject triggerJo = new JSONObject(triggerResult);
            // 该接口响应内容在 result 对象里（外层无 resultCode/success），checkResultCode 会误判失败，
            // 故优先看 result 是否存在；无 result 时才退回通用判定
            JSONObject result = triggerJo.optJSONObject("result");
            boolean ok = result != null || MessageUtil.checkResultCode(TAG, triggerJo);
            if (!ok) {
                Log.record("摇钱树触发未成功：" + (triggerResult.length() > 200 ? triggerResult.substring(0, 200) : triggerResult));
                return;
            }
            // 只记"已受理"：金额是触发响应当次返回的值，不作为"已到账收益"上报
            JSONObject awardInfo = result != null ? result.optJSONObject("awardInfo") : null;
            String amount = awardInfo != null ? awardInfo.optString("totalAmount", "") : "";
            Log.farm("💰领取奖励[摇钱树]");
        } catch (Throwable t) {
            Log.err(TAG, "triggerYebMoneyTree err:", t);
        }
    }

    /**
     * 砸金蛋
     */
    private void smashedGoldenEgg(int unsmashedGoldenEggs) {
        try {
            // 循环砸蛋，因为你的RPC方法不支持批量
            for (int i = 0; i < unsmashedGoldenEggs; i++) {
                String response = AntOrchardRpcCall.smashedGoldenEgg();
                JSONObject jo = new JSONObject(response);

                if (MessageUtil.checkResultCode(TAG, jo)) {

                    JSONObject goldenEggInfoVO = jo.optJSONObject("goldenEggInfoVO");
                    int unsmashedGoldenEggsNow = goldenEggInfoVO != null ? goldenEggInfoVO.optInt("unsmashedGoldenEggs") : 0;
                    JSONArray batchSmashedList = jo.optJSONArray("batchSmashedList");
                    if (batchSmashedList != null && batchSmashedList.length() > 0) {
                        for (int j = 0; j < batchSmashedList.length(); j++) {
                            JSONObject smashedItem = batchSmashedList.optJSONObject(j);
                            if (smashedItem != null) {
                                int manureCount = smashedItem.optInt("manureCount", 0);
                                boolean jackpot = smashedItem.optBoolean("jackpot", false);
                                String unsmashedGoldenEggsString = "";
                                if (unsmashedGoldenEggsNow >= 0) {
                                    unsmashedGoldenEggsString = "[剩蛋" + unsmashedGoldenEggsNow + "个]";
                                }

                                String jackpotMessage = jackpot ? "（触发大奖）" : "";
                                Log.farm("砸出肥料🎖️" + manureCount + "g" + unsmashedGoldenEggsString + jackpotMessage + "");
                                FarmFertilizerStats.add(manureCount);
                            }
                        }
                    }

                } else {
                    Log.farm("砸金蛋失败: " + jo.optString("resultDesc", "未知错误"));
                }

                // 每次砸蛋后等待一下
                TimeUtil.sleep(500);
            }
        } catch (Throwable t) {
            Log.err(TAG, "smashedGoldenEgg err:", t);
        }
    }

    /**
     * 领取小组件回访/浏览奖励。
     * <p>官方每次进入农场都会调，服务端返回
     * {@code {"canCollect":false,"manureCount":0,"needManualReceive":false,"success":true}}——
     * **没有 `orchardVisitAwardList` 结构**。原先按该字段解析，永远走"无奖励"分支并打误导性日志，
     * 调用点也因此被注释掉，导致这块奖励一直没领过。现按真实字段解析。
     */
    private void receiveOrchardVisitAward() {
        try {
            String response = AntOrchardRpcCall.receiveOrchardVisitAward();
            JSONObject jo = new JSONObject(response);
            if (!MessageUtil.checkSuccess(TAG, jo)) {
                Log.farm("领取回访奖励失败: " + response);
                return;
            }
            int manureCount = jo.optInt("manureCount", 0);
            boolean canCollect = jo.optBoolean("canCollect", false);
            boolean needManualReceive = jo.optBoolean("needManualReceive", false);
            if (manureCount > 0) {
                Log.farm("回访奖励🎖️[领取肥料*" + manureCount + "]");
                FarmFertilizerStats.add(manureCount);
            } else if (canCollect || needManualReceive) {
                Log.i("回访奖励🎖️有待领奖励[canCollect=" + canCollect + "#需手动领取=" + needManualReceive + "]");
            }
            // 无奖励时不打日志：官方每次进农场都会调一次，属正常空返回
        } catch (Throwable t) {
            Log.err(TAG, "receiveOrchardVisitAward err:", t);
        }
    }

    /**
     * 限时挑战活动
     */
    private void limitedTimeChallenge() {
        try {
            // 使用无参版本，因为你的RPC方法不支持参数
            String response = AntOrchardRpcCall.orchardSyncIndex();
            JSONObject root = new JSONObject(response);

            if (!MessageUtil.checkResultCode(TAG, root)) {
                Log.record("orchardSyncIndex 查询失败: " + response);
                return;
            }

            JSONObject challenge = root.optJSONObject("limitedTimeChallenge");
            if (challenge == null) {
                Log.record("limitedTimeChallenge 字段不存在或为 null");
                return;
            }

            int currentRound = challenge.optInt("currentRound", 0);
            if (currentRound <= 0) {
                Log.record("currentRound 无效：" + currentRound);
                return;
            }

            JSONArray taskArray = challenge.optJSONArray("limitedTimeChallengeTasks");
            if (taskArray == null) {
                Log.record("limitedTimeChallengeTasks 字段不存在或不是数组");
                return;
            }

            int targetIdx = currentRound - 1;
            if (targetIdx < 0 || targetIdx >= taskArray.length()) {
                Log.record("当前轮数 " + currentRound + " 对应下标 " + targetIdx + " 超出数组长度: " + taskArray.length());
                return;
            }

            JSONObject roundTask = taskArray.optJSONObject(targetIdx);
            if (roundTask == null) {
                Log.record("第 " + currentRound + " 轮任务不存在");
                return;
            }

            boolean ongoing = roundTask.optBoolean("ongoing", false);
            String MtaskStatus = roundTask.optString("taskStatus");
            String MtaskId = roundTask.optString("taskId");
            int MawardCount = roundTask.optInt("awardCount", 0);

            if ("FINISHED".equals(MtaskStatus) && ongoing) {
                Log.record("第 " + currentRound + " 轮 奖励未领取，尝试领取");
                String awardResp = AntOrchardRpcCall.receiveTaskAward("ORCHARD_LIMITED_TIME_CHALLENGE", MtaskId);
                JSONObject joo = new JSONObject(awardResp);
                if (MessageUtil.checkResultCode(TAG, joo)) {
                    Log.farm("第 " + currentRound + " 轮 限时任务🎁[肥料 * " + MawardCount + "]");
                    FarmFertilizerStats.add(MawardCount);
                } else {
                    String desc = joo.optString("desc", "未知错误");
                    Log.record("芭芭农场 限时任务 错误：" + desc);
                }
                return;
            }

            if (!"TODO".equals(roundTask.optString("taskStatus"))) {
                Log.record("警告：第 " + currentRound + " 轮任务非 TODO，状态=" + roundTask.optString("taskStatus"));
                return;
            }

            JSONArray childTasks = roundTask.optJSONArray("childTaskList");
            if (childTasks == null) {
                Log.record("警告：第 " + currentRound + " 轮无子任务列表");
                return;
            }

            Log.record("开始处理第 " + currentRound + " 轮的 " + childTasks.length() + " 个子任务");

            for (int i = 0; i < childTasks.length(); i++) {
                JSONObject child = childTasks.optJSONObject(i);
                if (child == null || !"TODO".equals(child.optString("taskStatus"))) {
                    continue;
                }

                String childTaskId = child.optString("taskId", "未知ID");
                String actionType = child.optString("actionType");
                String groupId = child.optString("groupId");
                String sceneCode = child.optString("sceneCode");

                if ("GROUP_1_STEP_3_GAME_WZZT_30s".equals(groupId)) {
                    continue;
                }

                Log.record("------ 开始处理子任务 " + i + " | ID=" + childTaskId + " ------");

                switch (actionType) {
                    case "SPREAD_MANURE":
                        int taskRequire = child.optInt("taskRequire", 0);
                        int taskProgress = child.optInt("taskProgress", 0);
                        int need = taskRequire - taskProgress;
                        // 219 模式下给道具突破留最后 1 次施肥
                        need = limitSpreadTimesFor219(need);
                        if (need > 0) {
                            Log.record("施肥任务需补充 " + need + " 次");
                            for (int j = 0; j < need; j++) {
                                // 修复：传递正确的wua参数
                                String wua = getWua();
                                String spreadResultStr = AntOrchardRpcCall.orchardSpreadManure("main", false, wua);
                                Log.record("施肥第 " + (j + 1) + " 次结果：" + spreadResultStr);
                                JSONObject resultJson = new JSONObject(spreadResultStr);
                                if (!MessageUtil.checkResultCode(TAG, resultJson)) {
                                    Log.record("芭芭农场 orchardSpreadManure 错误：" + resultJson.optString("resultDesc"));
                                    return;
                                }
                            }
                            Log.farm("施肥任务🧾[完成]#" + need + "次");
                        }
                        break;

                    case "GAME_CENTER":
                        String r = AntOrchardRpcCall.noticeGame("2021004165643274");
                        JSONObject jr = new JSONObject(r);
                        if (MessageUtil.checkResultCode(TAG, jr)) {
                            Log.farm("游戏任务🧾[触发]#成功，子任务应当自动完成");
                        } else {
                            Log.farm("游戏任务⚠️[触发]#失败:" + r);
                        }
                        break;

                    case "VISIT":
                        // 广告任务处理（简化为直接完成）
                        JSONObject displayCfg = child.optJSONObject("taskDisplayConfig");
                        if (displayCfg == null || displayCfg.optString("targetUrl", "").isEmpty()) {
                            Log.record("任务没有 taskDisplayConfig，无法继续");
                            continue;
                        }

                        // 走统一策略：完成后按列表核对；400000040 时由策略代为伪申报
                        // 注意：这里 childTaskId 作为 taskType 参数传递
                        TaskAttemptPolicy.handle(
                                "orchard::limitedtime::" + sceneCode + "/" + childTaskId,
                                "农场限时挑战广告任务", null,
                                () -> attemptLimitedTimeVisit(sceneCode, childTaskId), Log::farm,
                                new TaskAttemptPolicy.Site("AntOrchardTaskList", "农场限时挑战",
                                        childTaskId, sceneCode,
                                        (k) -> probeLimitedTimeChildStatus(childTaskId))
                                        .withScene("ORCHARD").withSource("ANTFARM_ORCHARD"));
                        break;

                    default:
                        Log.record("无法处理的任务类型：" + childTaskId + " | actionType=" + actionType);
                        break;
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "limitedTimeChallenge err:", t);
        }
    }

    // 内部枚举定义
    public enum PlantScene {
        main("主场景"), yeb("余额宝场景");

        private final String nickname;

        PlantScene(String nickname) {
            this.nickname = nickname;
        }

        public String nickname() {
            return nickname;
        }

        public static PlantScene[] getEntries() {
            return values();
        }

        // 用于获取选项列表的静态方法
        public static List<String> getList() {
            List<String> list = new ArrayList<>();
            for (PlantScene scene : values()) {
                list.add(scene.name());
            }
            return list;
        }
    }

    public interface DriveAnimalType {
        int NONE = 0;
        int ALL = 1;
        String[] nickNames = {"不操作", "驱赶所有"};
    }

    public enum TaskStatus {
        TODO, FINISHED, RECEIVED
    }

    /* ================= 农场广告权益任务（扩展广告 / 施肥礼包广告 / 任务肥料） ================= */

    /** 手动运行入口：直接跑一轮广告权益，不看开关 */
    public static void runOrchardSilentRound() {
        collectOrchardAdFertilizer(true);
    }

    /** 主流程入口：开关打开时才执行，异常只写异常日志不中断主流程 */
    private void collectOrchardAdFertilizer() {
        if (!Boolean.TRUE.equals(orchardAdRightsTask.getValue())) {
            return;
        }
        collectOrchardAdFertilizer(false);
    }

    private static void collectOrchardAdFertilizer(boolean manual) {
        try {
            runExpandAdLoop();
            TimeUtil.sleep(RandomUtil.nextInt(1200, 2000));
            runFeedsAdLoop();
            runManureClaimLoop();
        } catch (Throwable t) {
            Log.err(TAG, "农场广告权益任务异常:", t);
            Log.record("农场广告权益⚠️[执行异常：" + t.getMessage() + "]");
        }
    }

    /** 扩展推荐位广告：申请互动 → 等 5~8s → 结算领肥；服务端频控已达上限时直接收工 */
    private static void runExpandAdLoop() {
        int done = 0;
        int totalGram = 0;
        try {
            for (int i = 0; i < 10; i++) {
                String created = AntOrchardRpcCall.openAdSlot();
                if (created == null || created.isEmpty()) {
                    Log.record("农场广告权益⏸️[扩展广告]第" + (i + 1) + "轮无返回，结束");
                    break;
                }
                JSONObject c = new JSONObject(created);
                if (!gatewayOk(c)) {
                    String errCode = c.optString("errCode", c.optString("resultCode", ""));
                    if ("1009".equals(errCode) || "400000040".equals(errCode)) {
                        Log.record("农场广告权益⏸️[扩展广告]服务端风控/不支持(code=" + errCode + ")，立即停止");
                    } else {
                        Log.record("农场广告权益⏸️[扩展广告]第" + (i + 1) + "轮申请失败：" + gatewayBrief(c));
                    }
                    break;
                }
                JSONObject limit = c.optJSONObject("frequencyLimitInfo");
                if (limit != null && limit.optBoolean("reachFrequencyLimit", false)) {
                    Log.record("农场广告权益⏭️[扩展广告]已达当日频控上限，今日不再领");
                    break;
                }
                String bizId = pickPlayBizId(c);
                if (bizId.isEmpty()) {
                    Log.record("农场广告权益⏸️[扩展广告]第" + (i + 1) + "轮未返回播放业务号，结束");
                    break;
                }
                TimeUtil.sleep(RandomUtil.nextInt(5000, 8000));
                String settled = AntOrchardRpcCall.settleAdSlot(bizId);
                if (settled == null || settled.isEmpty()) {
                    Log.record("农场广告权益⏸️[扩展广告]第" + (i + 1) + "轮结算无返回，结束");
                    break;
                }
                JSONObject s = new JSONObject(settled);
                if (!gatewayOk(s)) {
                    String errCode = s.optString("errCode", s.optString("resultCode", ""));
                    if ("1009".equals(errCode) || "400000040".equals(errCode)) {
                        Log.record("农场广告权益⏸️[扩展广告]服务端风控/不支持(code=" + errCode + ")，立即停止");
                    } else {
                        Log.record("农场广告权益⏸️[扩展广告]第" + (i + 1) + "轮结算失败：" + gatewayBrief(s));
                    }
                    break;
                }
                int gram = extractRewardGram(s);
                done++;
                if (gram > 0) {
                    totalGram += gram;
                    Log.farm("农场广告施肥🎁[扩展广告+" + gram + "g][累计" + totalGram + "g]");
                } else {
                    Log.farm("农场广告施肥🎁[扩展广告第" + done + "次完成]");
                }
                TimeUtil.sleep(RandomUtil.nextInt(3000, 5000));
            }
            if (done > 0) {
                Log.record("农场广告权益📊[扩展广告]完成" + done + "次，累计+" + totalGram + "g");
            }
        } catch (Throwable t) {
            Log.err(TAG, "扩展广告 err:", t);
            Log.record("农场广告权益⚠️[扩展广告异常：" + t.getMessage() + "]");
        }
    }

    /** 施肥礼包广告：查广告位 → 等 5~8s → 带事件信息结算；服务端 602 即当日次数用满，打标记后当天跳过 */
    private static void runFeedsAdLoop() {
        final String spaceCode = "SFLBQFDC_FEEDS_20250221144710";
        if (Status.hasFlagToday("orchard::sflbqfdc_done")) {
            Log.record("农场广告权益⏭️[施肥礼包广告]今日已达上限，跳过");
            return;
        }
        int done = 0;
        int totalGram = 0;
        try {
            for (int i = 0; i < 55; i++) {
                String info = AntOrchardRpcCall.fetchAdSlotInfo(spaceCode,
                        "u_sf1fe_" + Long.toHexString(System.currentTimeMillis()));
                if (info == null || info.isEmpty()) {
                    Log.record("农场广告权益⏸️[施肥礼包广告]第" + (i + 1) + "轮无返回，结束");
                    break;
                }
                JSONObject root = new JSONObject(info);
                JSONObject playing = root.optJSONObject("playingResult");
                if (playing == null) {
                    JSONObject data = root.optJSONObject("resData");
                    if (data != null) {
                        playing = data.optJSONObject("playingResult");
                    }
                }
                if (playing == null) {
                    Log.record("农场广告权益⏸️[施肥礼包广告]第" + (i + 1) + "轮无广告可播，结束");
                    break;
                }
                String bizId = playing.optString("playingBizId");
                JSONObject detail = playing.optJSONObject("eventRewardDetail");
                JSONArray rewards = detail == null ? null : detail.optJSONArray("eventRewardInfoList");
                JSONObject event = rewards != null && rewards.length() > 0 ? rewards.optJSONObject(0) : null;
                if (bizId.isEmpty() || event == null) {
                    Log.record("农场广告权益⏸️[施肥礼包广告]第" + (i + 1) + "轮返回缺播放号或奖励信息，结束");
                    break;
                }
                TimeUtil.sleep(RandomUtil.nextInt(5000, 8000));
                String settled = AntOrchardRpcCall.settleAdSlotWithEvent(bizId, "", spaceCode, event);
                if (settled == null || settled.isEmpty()) {
                    Log.record("农场广告权益⏸️[施肥礼包广告]第" + (i + 1) + "轮结算无返回，结束");
                    break;
                }
                JSONObject s = new JSONObject(settled);
                if (!gatewayOk(s)) {
                    String errCode = s.optString("errCode", s.optString("resultCode", ""));
                    if ("602".equals(errCode)) {
                        Status.flagToday("orchard::sflbqfdc_done");
                        Log.record("农场广告权益✅[施肥礼包广告]已达今日上限(602)，明天再来");
                    } else if ("1009".equals(errCode) || "400000040".equals(errCode)) {
                        Log.record("农场广告权益⏸️[施肥礼包广告]服务端风控/不支持(code=" + errCode + ")，立即停止");
                    } else {
                        Log.record("农场广告权益⏸️[施肥礼包广告]第" + (i + 1) + "轮结算失败：" + gatewayBrief(s));
                    }
                    break;
                }
                int gram = extractRewardGram(s);
                if (gram <= 0) {
                    gram = event.optInt("rewardAmount", event.optInt("rewardNum", 0));
                }
                if (gram <= 0) {
                    gram = pickIntByKey(event, "rewardPrice");
                }
                done++;
                if (gram > 0) {
                    totalGram += gram;
                    Log.farm("农场广告施肥🎁[施肥礼包广告+" + gram + "g][第" + done + "次][累计" + totalGram + "g]");
                } else {
                    Log.farm("农场广告施肥🎁[施肥礼包广告第" + done + "次完成]");
                }
                TimeUtil.sleep(RandomUtil.nextInt(3000, 5000));
            }
            if (done > 0) {
                Log.record("农场广告权益📊[施肥礼包广告]完成" + done + "次，累计+" + totalGram + "g");
            }
        } catch (Throwable t) {
            Log.err(TAG, "施肥礼包广告 err:", t);
            Log.record("农场广告权益⚠️[施肥礼包广告异常：" + t.getMessage() + "]");
        }
    }

    /** 任务肥料：只领奖励为 MANURE 且已完成待领的任务，走 triggerTbTask */
    private static void runManureClaimLoop() {
        int claimed = 0;
        try {
            String result = AntOrchardRpcCall.orchardListTask();
            if (result == null || result.isEmpty()) {
                return;
            }
            JSONObject root = new JSONObject(result);
            if (!MessageUtil.checkResultCode(TAG, root)) {
                return;
            }
            JSONArray tasks = root.optJSONArray("taskList");
            if (tasks == null || tasks.length() == 0) {
                return;
            }
            for (int i = 0; i < tasks.length(); i++) {
                JSONObject t = tasks.optJSONObject(i);
                if (t == null) {
                    continue;
                }
                JSONObject display = t.optJSONObject("taskDisplayConfig");
                if (display == null || !"MANURE".equals(display.optString("awardType"))) {
                    continue;
                }
                String state = t.optString("taskStatus");
                if (state.isEmpty()) {
                    JSONObject ext = t.optJSONObject("extend");
                    if (ext != null) {
                        state = ext.optString("taskStatus");
                    }
                }
                if (!"FINISHED".equals(state)) {
                    continue;
                }
                String taskId = t.optString("taskId");
                if (taskId.isEmpty()) {
                    taskId = t.optString("groupId");
                }
                if (taskId.isEmpty()) {
                    taskId = t.optString("taskType");
                }
                if (taskId.isEmpty()) {
                    continue;
                }
                String plantType = t.optString("taskPlantType");
                if (plantType.isEmpty()) {
                    plantType = "ANTIEP";
                }
                AntOrchardRpcCall.triggerTbTask(taskId, plantType);
                claimed++;
                String title = t.optString("taskTitle", t.optString("title", taskId));
                Log.farm("农场广告施肥🎁[任务肥料：" + title + "]");
                TimeUtil.sleep(RandomUtil.nextInt(500, 1200));
            }
            if (claimed > 0) {
                Log.record("农场广告权益📊[任务肥料]领取" + claimed + "个已完成任务");
            }
        } catch (Throwable t) {
            Log.err(TAG, "任务肥料 err:", t);
            Log.record("农场广告权益⚠️[任务肥料异常：" + t.getMessage() + "]");
        }
    }

    /** 广告网关成功判定：success=true 或 errCode=="0" */
    private static boolean gatewayOk(JSONObject jo) {
        return jo != null && (jo.optBoolean("success", false) || "0".equals(jo.optString("errCode")));
    }

    private static String gatewayBrief(JSONObject jo) {
        if (jo == null) {
            return "null";
        }
        String code = jo.optString("errCode", jo.optString("resultCode", ""));
        String msg = jo.optString("errMsg", jo.optString("memo", ""));
        return (code.isEmpty() ? "code=?" : "code=" + code) + (msg.isEmpty() ? "" : " " + msg);
    }

    /** 从结算回包里找奖励克数：优先 rewardInfo[0].rewardPrice，其次递归找常见字段 */
    private static int extractRewardGram(JSONObject jo) {
        if (jo == null) {
            return 0;
        }
        try {
            JSONArray rewardInfo = jo.optJSONArray("rewardInfo");
            if (rewardInfo == null) {
                JSONObject data = jo.optJSONObject("data");
                if (data != null) {
                    rewardInfo = data.optJSONArray("rewardInfo");
                }
            }
            if (rewardInfo != null && rewardInfo.length() > 0) {
                JSONObject first = rewardInfo.optJSONObject(0);
                if (first != null) {
                    int v = pickIntByKey(first, "rewardPrice");
                    if (v <= 0) {
                        v = pickIntByKey(first, "rewardAmount");
                    }
                    if (v > 0) {
                        return v;
                    }
                }
            }
            int v = pickIntByKey(jo, "rewardPrice");
            if (v <= 0) {
                v = pickIntByKey(jo, "rewardAmount");
            }
            return v;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int pickIntByKey(JSONObject jo, String key) {
        if (jo == null) {
            return 0;
        }
        try {
            if (jo.has(key)) {
                String raw = jo.optString(key, "");
                int v = 0;
                try {
                    v = (int) Double.parseDouble(raw);
                } catch (Throwable ignored) {
                    v = 0;
                }
                if (v > 0) {
                    return v;
                }
            }
            Iterator<String> keys = jo.keys();
            while (keys.hasNext()) {
                Object val = jo.opt(keys.next());
                if (val instanceof JSONObject) {
                    int v = pickIntByKey((JSONObject) val, key);
                    if (v > 0) {
                        return v;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static String pickPlayBizId(JSONObject jo) {
        String v = jo.optString("playBizId");
        if (!v.isEmpty()) {
            return v;
        }
        JSONObject info = jo.optJSONObject("interactionInfo");
        if (info != null) {
            v = info.optString("playBizId");
        }
        if (!v.isEmpty()) {
            return v;
        }
        JSONObject data = jo.optJSONObject("resultData");
        if (data != null) {
            v = data.optString("playBizId");
        }
        return v == null ? "" : v;
    }
}