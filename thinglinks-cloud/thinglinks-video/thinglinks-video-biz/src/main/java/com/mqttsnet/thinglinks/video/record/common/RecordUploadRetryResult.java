package com.mqttsnet.thinglinks.video.record.common;

/**
 * 一轮录像补传的聚合结果。
 *
 * @param processed    本轮选中的待补传记录数
 * @param succeeded    补传成功并已回填 fileId 的记录数
 * @param failed       本轮仍然失败的记录数
 * @param localDeleted 补传成功后顺带删掉流媒体节点本地副本的记录数
 */
public record RecordUploadRetryResult(int processed, int succeeded, int failed, int localDeleted) {

    public RecordUploadRetryResult {
        if (processed < 0 || succeeded < 0 || failed < 0 || localDeleted < 0
                || processed != succeeded + failed
                || localDeleted > succeeded) {
            throw new IllegalArgumentException("invalid record upload retry counts");
        }
    }
}
