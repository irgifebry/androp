/// How a probe path is qualified for the Gate 0 verdict.
///
/// A diagnostic-only path (for example one that needs privileges a
/// normal APK cannot obtain) can never pass the gate.
enum Qualification { normalApk, diagnosticOnly }

/// The verdict for a single probe path.
enum GateVerdict {
  passProvisionalMac,
  partialOnly,
  negativeConclusive,
  inconclusive,
  diagnosticOnly,
}

/// Evidence collected for one probe path.
class PathEvidence {
  final String pathId;
  final bool applePeerSeen;
  final bool tlsEstablished;
  final bool infoOrAskExchanged;
  final bool positiveControlPassed;
  final int attempts;
  final Qualification qualification;

  const PathEvidence({
    required this.pathId,
    required this.applePeerSeen,
    required this.tlsEstablished,
    required this.infoOrAskExchanged,
    required this.positiveControlPassed,
    required this.attempts,
    required this.qualification,
  });
}

/// Returns the Gate 0 verdict for [e].
///
/// Rules are applied in order:
/// (a) a failed positive control makes the result inconclusive;
/// (b) a diagnostic-only path never passes;
/// (c) peer seen, TLS established, and INFO/ASK exchanged is a
///     provisional pass;
/// (d) three or more attempts is a conclusive negative;
/// (e) a peer or TLS signal alone is only partial;
/// (f) anything else is inconclusive.
GateVerdict verdictFor(PathEvidence e) {
  if (!e.positiveControlPassed) {
    return GateVerdict.inconclusive;
  }
  if (e.qualification == Qualification.diagnosticOnly) {
    return GateVerdict.diagnosticOnly;
  }
  if (e.applePeerSeen && e.tlsEstablished && e.infoOrAskExchanged) {
    return GateVerdict.passProvisionalMac;
  }
  if (e.attempts >= 3) {
    return GateVerdict.negativeConclusive;
  }
  if (e.applePeerSeen || e.tlsEstablished) {
    return GateVerdict.partialOnly;
  }
  return GateVerdict.inconclusive;
}
