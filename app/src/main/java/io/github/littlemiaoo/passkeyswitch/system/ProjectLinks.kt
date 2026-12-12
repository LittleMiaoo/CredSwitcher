package io.github.littlemiaoo.passkeyswitch.system

object ProjectLinks {
    private const val REPOSITORY = "LittleMiaoo/CredSwitcher"
    val source = if (REPOSITORY.isEmpty()) "" else "https://github.com/$REPOSITORY"
    val license = if (source.isEmpty()) "" else "$source/blob/HEAD/LICENSE"
    val releases = if (source.isEmpty()) "" else "$source/releases"
    val issues = if (source.isEmpty()) "" else "$source/issues"
    val latestReleaseApi = if (source.isEmpty()) "" else "https://api.github.com/repos/$REPOSITORY/releases/latest"
}
