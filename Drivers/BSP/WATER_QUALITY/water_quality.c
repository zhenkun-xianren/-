#include "adc.h"

extern float adc1_channel_value[];

void water_quality_init(void)
{
    adc_init();
}

void water_quality_read(void)
{
    adc1_channel_value[0] = adc_get_result(ADC_ADC1_CHY0);
    adc1_channel_value[1] = adc_get_result(ADC_ADC1_CHY8);
}