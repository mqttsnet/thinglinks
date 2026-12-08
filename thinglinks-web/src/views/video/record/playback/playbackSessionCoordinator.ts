export interface PlaybackTupleOwner {
  readonly deviceIdentification: string;
  readonly channelIdentification: string;
}

const tupleTails = new Map<string, Promise<void>>();

function getTupleKey(owner: PlaybackTupleOwner): string {
  return JSON.stringify([owner.deviceIdentification, owner.channelIdentification]);
}

/**
 * Serializes backend operations that address a playback session only by device/channel.
 * The map is module-scoped so a replacement component instance observes the prior tail.
 * Different tuples have independent tails and never block one another.
 */
export function enqueuePlaybackTupleOperation<T>(
  owner: PlaybackTupleOwner,
  operation: () => Promise<T>,
): Promise<T> {
  const tupleKey = getTupleKey(owner);
  const previous = tupleTails.get(tupleKey) ?? Promise.resolve();
  const result = previous.then(operation);
  const settled = result.then(
    () => undefined,
    () => undefined,
  );

  tupleTails.set(tupleKey, settled);
  void settled.then(() => {
    if (tupleTails.get(tupleKey) === settled) {
      tupleTails.delete(tupleKey);
    }
  });
  return result;
}
