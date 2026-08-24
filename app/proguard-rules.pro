# Spec VII.5.5: R8 full mode is part of the size budget. Keep rules stay narrow —
# every broad -keep is bytes we agreed not to spend.

# Compose keeps itself; nothing extra needed for the current dependency set.

# Tool registry entries are referenced only through the registry, never reflectively.
# If that ever changes, add the keep here rather than widening the package rule.
