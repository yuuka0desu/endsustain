#version 150
uniform sampler2D DiffuseSampler;
uniform vec2 OutSize;
in vec2 texCoord;
out vec4 fragColor;
void main() {
    vec2 p = texCoord - vec2(0.5);
    vec3 color = texture(DiffuseSampler, texCoord).rgb;
    float value = dot(color, vec3(0.2126, 0.7152, 0.0722));
    float edge = smoothstep(0.16, 0.71, length(p));
    float gray = clamp((value - 0.42) * 1.08 + 0.44, 0.0, 1.0);
    fragColor = vec4(vec3(gray * (1.0 - 0.24 * edge)), 1.0);
}
