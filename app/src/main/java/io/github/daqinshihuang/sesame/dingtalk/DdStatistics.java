package io.github.daqinshihuang.sesame.dingtalk;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.File;
import java.util.Calendar;

import io.github.daqinshihuang.sesame.util.FileUtil;
import io.github.daqinshihuang.sesame.util.JsonUtil;
import io.github.daqinshihuang.sesame.util.Log;
import lombok.Data;

/**
 * 钉钉侧全局统计: 贴送、贴收、公益林浇水能量, 按年/月/日累计。
 * 结构与支付宝侧 statistics.json 保持一致, 文件位于钉钉媒体目录 sesame/statistics.json。
 */
@Data
public class DdStatistics {

    private static final String TAG = DdStatistics.class.getSimpleName();

    public static final DdStatistics INSTANCE = new DdStatistics();

    private static volatile boolean loaded;

    // JSON 键必须写死：这三层结构跨版本共享同一个文件，一旦被 R8 改名，
    // 新版本写出的键与旧文件对不上，历史累计就只能从 0 重新开始。
    @JsonProperty("year")
    private TimeStatistics year = new TimeStatistics();
    @JsonProperty("month")
    private TimeStatistics month = new TimeStatistics();
    @JsonProperty("day")
    private TimeStatistics day = new TimeStatistics();

    /** 供 Kotlin（首页统计卡）直接调用：Kotlin 编译器不跑 Lombok，看不到 @Data 生成的 getter */
    public TimeStatistics getYear() {
        return year;
    }

    public TimeStatistics getMonth() {
        return month;
    }

    public TimeStatistics getDay() {
        return day;
    }

    /** 钉钉媒体目录下的 statistics.json。 */
    private static File statisticsFile() {
        return new File(DdConfig.getBaseDirectory(), "statistics.json");
    }

    /** 从磁盘重新读取, 供任务启动和设置页/主界面刷新使用。 */
    public static synchronized DdStatistics load() {
        try {
            File file = statisticsFile();
            if (file.exists()) {
                String json = FileUtil.readFromFile(file);
                if (json != null && !json.trim().isEmpty()) {
                    applyJson(json);
                }
            } else {
                JsonUtil.copyMapper().updateValue(INSTANCE, new DdStatistics());
                FileUtil.write2File(JsonUtil.toFormatJsonString(INSTANCE), file);
                Log.system(TAG, "初始化 statistics.json");
            }
        } catch (Throwable t) {
            // 只在第一次失败时打完整堆栈：该文件每次任务刷新都会读，
            // 坏文件不修就会每个轮次刷一遍同样的异常，把日志页刷满。
            if (!formatErrorLogged) {
                formatErrorLogged = true;
                Log.printStackTrace(TAG, t);
                Log.error(TAG, "统计文件格式有误，内存已重置（未覆盖磁盘）");
            }
            try {
                JsonUtil.copyMapper().updateValue(INSTANCE, new DdStatistics());
            } catch (JsonMappingException e) {
                Log.printStackTrace(TAG, e);
            }
        }
        loaded = true;
        return INSTANCE;
    }

    /** 坏文件只报一次，避免每轮刷新重复刷屏 */
    private static volatile boolean formatErrorLogged;

    /**
     * 按字段逐个取值，不把整份 JSON 直接绑定到类型上。
     * <p>统计文件是跨版本、跨端共享的，旧版本或多端写出的字段形状可能不一样；
     * 交给 Jackson 直接构造对象时，遇到一处不兼容就会整份解析失败并丢失历史累计。
     * 这里改成树遍历：认识的字段按数值读，不认识的忽略，缺字段保留内存现值。
     */
    private static void applyJson(String json) throws Exception {
        JsonNode root = JsonUtil.copyMapper().readTree(json);
        // 兼容被二次转义保存的文件（内容是 JSON 字符串而不是对象）
        if (root != null && root.isTextual()) {
            root = JsonUtil.copyMapper().readTree(root.asText());
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("统计文件根节点不是对象");
        }
        readTime(root.get("year"), INSTANCE.year);
        readTime(root.get("month"), INSTANCE.month);
        readTime(root.get("day"), INSTANCE.day);
    }

    private static void readTime(JsonNode node, TimeStatistics target) {
        if (node == null || target == null) {
            return;
        }
        if (node.isNumber()) {
            // 兼容「只存时间戳」的极简写法
            target.time = node.asInt(target.time);
            return;
        }
        if (!node.isObject()) {
            return;
        }
        target.time = intOf(node.get("time"), target.time);
        target.sent = intOf(node.get("sent"), target.sent);
        target.received = intOf(node.get("received"), target.received);
        target.watering = intOf(node.get("watering"), target.watering);
    }

    private static int intOf(JsonNode node, int fallback) {
        if (node == null || node.isNull()) {
            return fallback;
        }
        if (node.isNumber()) {
            return node.asInt(fallback);
        }
        if (node.isTextual()) {
            try {
                return Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static synchronized void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    /** 给别人有效贴贴时累计贴送能量。 */
    public static synchronized void addSent(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.sent += energy;
        INSTANCE.month.sent += energy;
        INSTANCE.year.sent += energy;
        write();
    }

    /** 收到别人有效贴贴时累计贴收能量。 */
    public static synchronized void addReceived(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.received += energy;
        INSTANCE.month.received += energy;
        INSTANCE.year.received += energy;
        write();
    }

    /** 公益林成功浇水时按本次浇水能量累计。 */
    public static synchronized void addWatering(int energy) {
        if (energy <= 0) {
            return;
        }
        ensureLoaded();
        updateDay(Calendar.getInstance());
        INSTANCE.day.watering += energy;
        INSTANCE.month.watering += energy;
        INSTANCE.year.watering += energy;
        write();
    }

    public static synchronized void save() {
        ensureLoaded();
        updateDay(Calendar.getInstance());
        write();
    }

    private static void write() {
        try {
            FileUtil.write2File(JsonUtil.toFormatJsonString(INSTANCE), statisticsFile());
        } catch (Throwable t) {
            Log.printStackTrace(TAG, t);
        }
    }

    /** 跨年/月/日时清零对应周期, 与支付宝侧 Statistics 一致。 */
    public static synchronized boolean updateDay(Calendar nowCalendar) {
        int ye = nowCalendar.get(Calendar.YEAR);
        int mo = nowCalendar.get(Calendar.MONTH) + 1;
        int da = nowCalendar.get(Calendar.DAY_OF_MONTH);
        if (ye != INSTANCE.year.time) {
            INSTANCE.year.reset(ye);
            INSTANCE.month.reset(mo);
            INSTANCE.day.reset(da);
        } else if (mo != INSTANCE.month.time) {
            INSTANCE.month.reset(mo);
            INSTANCE.day.reset(da);
        } else if (da != INSTANCE.day.time) {
            INSTANCE.day.reset(da);
        } else {
            return false;
        }
        return true;
    }

    @Data
    public static class TimeStatistics {
        @JsonProperty("time")
        int time;
        @JsonProperty("sent")
        int sent;
        @JsonProperty("received")
        int received;
        @JsonProperty("watering")
        int watering;

        public TimeStatistics() {
        }

        /** 供 Kotlin 调用，理由同上 */
        public int getSent() {
            return sent;
        }

        public int getReceived() {
            return received;
        }

        public int getWatering() {
            return watering;
        }

        TimeStatistics(int i) {
            reset(i);
        }

        public void reset(int i) {
            time = i;
            sent = 0;
            received = 0;
            watering = 0;
        }
    }
}
