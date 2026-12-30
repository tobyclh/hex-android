#include <android/NeuralNetworks.h>
#include <stdio.h>
int main() {
  uint32_t n = 0;
  if (ANeuralNetworks_getDeviceCount(&n))
    return 1;
  for (uint32_t i = 0; i < n; i++) {
    ANeuralNetworksDevice *d;
    const char *s = "";
    int32_t type = 0;
    int64_t level = 0;
    if (ANeuralNetworks_getDevice(i, &d))
      continue;
    ANeuralNetworksDevice_getName(d, &s);
    ANeuralNetworksDevice_getType(d, &type);
    ANeuralNetworksDevice_getFeatureLevel(d, &level);
    printf("%s type=%d level=%lld\n", s, type, (long long)level);
  }
}
