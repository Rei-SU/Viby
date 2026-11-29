package space.ondavi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation

@Composable
internal fun UtilityHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(top = OndaviSpace.small, bottom = OndaviSpace.medium),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OndaviBackButton(onBack)
        Text(title, Modifier.weight(1f).semantics { heading() }, style = OndaviType.screen)
    }
}

@Composable
internal fun UtilityPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(OndaviShape.card).background(OndaviColor.raised).padding(OndaviSpace.medium),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        content = content
    )
}

@Composable
internal fun UtilityNotice(message: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Text(
        message,
        modifier.fillMaxWidth().clip(OndaviShape.small).background(OndaviColor.elevated)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) OndaviColor.danger else OndaviColor.text,
        style = OndaviType.body
    )
}

@Composable
internal fun UtilityField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None
) {
    OutlinedTextField(
        value, onValueChange, modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        label = { Text(label) }, shape = OndaviShape.artwork, keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = OndaviColor.accent, unfocusedBorderColor = OndaviColor.outline,
            focusedContainerColor = OndaviColor.raised, unfocusedContainerColor = OndaviColor.raised
        )
    )
}
