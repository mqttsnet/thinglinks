package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatformChannel;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformChannelService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Single source of truth for a superior platform's exposed-channel authorization snapshot. */
@Service
public class SuperiorChannelAuthorizationService {

    private final VideoPlatformChannelService platformChannels;
    private final VideoChannelService channels;

    public SuperiorChannelAuthorizationService(VideoPlatformChannelService platformChannels,
                                               VideoChannelService channels) {
        this.platformChannels = Objects.requireNonNull(platformChannels, "platformChannels");
        this.channels = Objects.requireNonNull(channels, "channels");
    }

    /** 要求存在一条有效的关联关系，且其快照仍能对上一条有效的下级通道。 */
    public AuthorizedChannel requireUnique(VideoPlatform platform, String exposedId) {
        if (platform == null || platform.getId() == null || StrUtil.isBlank(exposedId)) {
            throw new AuthorizationException("platform channel authorization is incomplete");
        }
        List<VideoPlatformChannel> relations = platformChannels.listByPlatformId(platform.getId());
        if (relations == null) {
            relations = List.of();
        }
        List<VideoPlatformChannel> eligible = relations.stream()
                .filter(Objects::nonNull)
                .filter(relation -> Objects.equals(platform.getId(), relation.getPlatformId()))
                .filter(relation -> relation.getDeleted() == null || relation.getDeleted() == 0)
                .filter(relation -> relation.getDeviceChannelId() != null)
                .toList();
        List<Long> ids = eligible.stream().map(VideoPlatformChannel::getDeviceChannelId)
                .distinct().toList();
        List<VideoChannel> rows = ids.isEmpty() ? List.of() : channels.listByIds(ids);
        Map<Long, VideoChannel> byId = new LinkedHashMap<>();
        if (rows != null) {
            rows.stream().filter(Objects::nonNull).filter(row -> row.getId() != null)
                    .filter(row -> row.getDeleted() == null || row.getDeleted() == 0)
                    .forEach(row -> byId.putIfAbsent(row.getId(), row));
        }
        List<AuthorizedChannel> matches = new ArrayList<>();
        for (VideoPlatformChannel relation : eligible) {
            VideoChannel row = byId.get(relation.getDeviceChannelId());
            if (row == null || (StrUtil.isNotBlank(relation.getDeviceIdentification())
                    && !Objects.equals(relation.getDeviceIdentification(), row.getDeviceIdentification()))
                    || (StrUtil.isNotBlank(relation.getChannelIdentification())
                    && !Objects.equals(relation.getChannelIdentification(), row.getChannelIdentification()))) {
                continue;
            }
            String exposed = StrUtil.blankToDefault(StrUtil.trim(relation.getCustomGbId()),
                    row.getChannelIdentification());
            if (Objects.equals(exposedId, exposed)) {
                matches.add(new AuthorizedChannel(exposed, row.getDeviceIdentification(),
                        row.getChannelIdentification(), relation.getId(),
                        relation.getDeviceChannelId()));
            }
        }
        if (matches.size() != 1) {
            throw new AuthorizationException(
                    "channel is not uniquely assigned to this platform");
        }
        return matches.getFirst();
    }

    public record AuthorizedChannel(String exposedId, String deviceIdentification,
                                    String channelIdentification, Long relationId,
                                    Long relationDeviceChannelId) {
        public AuthorizedChannel(String exposedId, String deviceIdentification,
                                 String channelIdentification) {
            this(exposedId, deviceIdentification, channelIdentification, null, null);
        }
    }

    public static final class AuthorizationException extends RuntimeException {
        public AuthorizationException(String message) {
            super(message);
        }
    }
}
