#ifndef __LIGHT_INTENSITY_H__
#define __LIGHT_INTENSITY_H__

#include "main.h"

#define LIGHT_AdcChannel ADC_ADC1_CHY8
#define HUMIDITY_AdcChannel ADC_ADC1_CHY6

void Light_Intensity_Init(void);
uint16_t Get_Light_Intensity(void);
void light_intensity_test(void);
void light_intensity_Task(void*param);

#endif /* __LIGHT_INTENSITY_H__ */