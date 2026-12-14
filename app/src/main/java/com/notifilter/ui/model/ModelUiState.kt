package com.notifilter.ui.model

/** The on-device model as the UI shows it, on the Model screen and on Home. */
sealed interface ModelUiState {
    /** No model has been imported. */
    data object None : ModelUiState

    data object Importing : ModelUiState

    /**
     * A model is stored on the phone.
     *
     * [version] and [trainedAt] are ready to display. [recall] is recall on "important" (0..1), null if the file has
     * no metrics. A notification is removed when p(important) <= [threshold], which starts at the model's own value.
     * [error] says why the last import or delete failed; this model is still the installed one.
     */
    data class Active(
        val version: String,
        val trainedAt: String,
        val recall: Double?,
        val threshold: Float,
        val useModel: Boolean,
        val error: String? = null,
    ) : ModelUiState

    /** The last import failed and no model is installed; [message] is shown as it is. */
    data class Error(val message: String) : ModelUiState
}
