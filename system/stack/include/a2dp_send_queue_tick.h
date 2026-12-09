/*
 * SPDX-FileCopyrightText: The halogenOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <cstdint>

#include "internal_include/bt_target.h"

// The media data path holds packets back once L2CAP has this many packets queued for the channel.
inline constexpr uint32_t kMediaLinkHoldPackets = L2CAP_HIGH_PRI_MIN_XMIT_QUOTA;

// What happened to the send queue of the software encoder in one encoder tick.
struct A2dpSendQueueTick {
  // Packets in the queue at the tick.
  uint32_t queue_packets;
  // Packets taken from the queue by the media data path since the tick before.
  uint32_t sent_packets;
  // Times the media data path held a packet back since the tick before, because L2CAP has
  // kMediaLinkHoldPackets packets queued for the channel.
  uint32_t link_holds;
  // Times the queue overflowed and dropped the packets in it since the tick before.
  uint32_t queue_overflows;
  // Packets dropped by the media data path after it took them from the queue, since the tick
  // before.
  uint32_t data_path_drops;
  // Frames in the packets put into the queue by the encoder since the tick before.
  uint32_t frames;
  // The queue drops the packets in it when they plus the frame count passed by the encoder with an
  // arriving packet exceed this limit.
  uint32_t queue_limit_packets;
};
